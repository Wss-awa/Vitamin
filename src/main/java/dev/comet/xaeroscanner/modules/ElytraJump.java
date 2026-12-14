package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.utils.MovementSim;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BlockPosSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.movement.elytrafly.ElytraFly;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.misc.input.Input;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.Items;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/**
 * 移植自 SLM(SlimefunHelper) 的 me.matl114.hacks.modules.move.ElytraJump（显示名 "跳跳虎"）。
 *
 * 原理：贴地起跳后立刻展开鞘翅并保持固定俯角，落地再跳，用一串短滑翔沿固定方向持续前进。
 * 「2b2t无限耐久」= 滞空期间把位移/动作封包扣在本地，落地时一次性补发，让服务端看不到中间的滑翔刻。
 *
 * 相对原版的改动：
 *  - SLM 的 MovementManager 管线替换为直接改输入状态
 *  - 障碍避让（±50° 射线搜索）与 Baritone 接管没有移植（依赖 SLM 内部实现）
 *  - 路线用「起点 + 方向」表示，不再画线
 */
public class ElytraJump extends Module {

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> routeLock = sgGeneral.add(new BoolSetting.Builder()
            .name("路线锁定")
            .description("锁定一条直线方向，持续沿这条线跳跃滑翔。")
            .defaultValue(false)
            .build());

    private final Setting<Keybind> routeLockHotkey = sgGeneral.add(new KeybindSetting.Builder()
            .name("路线锁定快捷键")
            .description("按下后切换路线锁定。")
            .defaultValue(Keybind.none())
            .action(() -> routeLock.set(!routeLock.get()))
            .build());

    private final Setting<BlockPos> destination = sgGeneral.add(new BlockPosSetting.Builder()
            .name("当前目的地")
            .description("沿路线走过这个坐标后自动结束。")
            .defaultValue(new BlockPos(0, 0, 0))
            .build());

    private final Setting<Double> pitch = sgGeneral.add(new DoubleSetting.Builder()
            .name("俯仰角")
            .description("滑翔时固定的俯仰角（负值抬头，正值低头）。")
            .defaultValue(80.0)
            .range(-90.0, 90.0)
            .sliderRange(-90.0, 90.0)
            .build());

    private final Setting<Boolean> sneak = sgGeneral.add(new BoolSetting.Builder()
            .name("潜行")
            .description("保持潜行状态。")
            .defaultValue(false)
            .build());

    private final Setting<Double> groundHeight = sgGeneral.add(new DoubleSetting.Builder()
            .name("离地距离上限")
            .description("脚下这个距离内有方块就认为「在地面」，可以起跳。")
            .defaultValue(3.0)
            .range(0.0, 10.0)
            .sliderRange(0.0, 10.0)
            .build());

    private final Setting<Boolean> axisStrict = sgGeneral.add(new BoolSetting.Builder()
            .name("轴向自动吸附")
            .description("朝向接近 45 度的整数倍（正负 10 度内）时自动吸附到正方向。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> lockPitch = sgGeneral.add(new BoolSetting.Builder()
            .name("锁定俯仰")
            .description("滑翔时把俯仰角压到设定值；关掉后完全按你自己的视角飞。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> queuePackets = sgGeneral.add(new BoolSetting.Builder()
            .name("2b2t无限耐久")
            .description("滞空期间扣住位移封包，落地时补发，减少鞘翅耐久消耗。")
            .defaultValue(false)
            .build());

    private Vec3d routeOrigin;
    private Vec3d routeDirection;

    private Float originalYaw;
    private Float originalPitch;

    private final List<Packet<?>> heldPackets = new ArrayList<>();
    private boolean queueing;
    private boolean flushing;
    private boolean hopArmed;
    private int airborneTicks;

    public ElytraJump() {
        super(XaeroScannerAddon.CATEGORY, "跳跳虎",
                "贴地起跳 + 展开鞘翅，沿固定方向连续滑翔。");
    }

    @Override
    public void onActivate() {
        routeOrigin = null;
        routeDirection = null;
        heldPackets.clear();
        queueing = false;
        hopArmed = false;

        ElytraFly elytraFly = Modules.get().get(ElytraFly.class);
        if (elytraFly != null && elytraFly.isActive()) {
            warning("「鞘翅飞行」正在运行，会和本模块抢控制权导致回弹，建议先关掉。");
        }

        if (mc.player != null && !hasElytra()) {
            warning("胸甲槽没有鞘翅，无法展翼。");
        }
    }

    @Override
    public void onDeactivate() {
        releaseInputs();
        flushPackets();

        // 关闭时立刻停止滑翔，不然会因为惯性继续飞一段
        if (mc.player != null && mc.player.isGliding()) {
            try {
                mc.player.stopGliding();
            } catch (Throwable ignored) {
            }
        }

        routeOrigin = null;
        routeDirection = null;
        hopArmed = false;
        originalYaw = null;
        originalPitch = null;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null) return;

        // 记下你真实的视角，发包之后再还原 —— 原版 LegalMovementManager 的 resetRot 就是这个作用
        originalYaw = mc.player.getYaw();
        originalPitch = mc.player.getPitch();

        // 关键：起跳判定必须用 isOnGround，不能用「脚下 N 格有方块」
        boolean onGround = mc.player.isOnGround();
        boolean nearGround = hasGroundBelow(groundHeight.get());

        if (routeLock.get()) {
            if (routeDirection == null) initRoute();
            else if (reachedDestination()) {
                info("已到达目的地。");
                routeLock.set(false);
                routeOrigin = null;
                routeDirection = null;
            }
        } else {
            routeOrigin = null;
            routeDirection = null;
        }

        float yaw = mc.player.getYaw();
        if (routeDirection != null) yaw = yawOf(routeDirection);
        else if (axisStrict.get()) yaw = axis(yaw);

        // 贴地/在地时才绕障碍，空中保持原方向
        if (onGround || nearGround) yaw = avoidObstacle(yaw);

        // 地面上不锁视角；空中只在「锁定路线 / 轴向吸附」时锁朝向
        if (routeDirection != null || axisStrict.get()) mc.player.setYaw(yaw);

        // 俯仰只在空中强制，且受「锁定俯仰」开关控制
        if (!onGround && lockPitch.get()) mc.player.setPitch(pitch.get().floatValue());

        setSneak(sneak.get());

        if (onGround) {
            hopArmed = true;
            airborneTicks = 0;
            if (!heldPackets.isEmpty()) flushPackets();
            queueing = false;

            press(true, true, true);
        } else {
            press(true, false, true);
            airborneTicks++;

            if (queuePackets.get() && mc.player.isGliding()) queueing = true;
        }
    }

    /**
     * 移动和封包都已经算完，把视角还给鼠标。
     * 不还原的话，滑翔期间俯仰会被死死压在设定值上，鼠标转不动。
     */
    @EventHandler
    private void onTickPost(TickEvent.Post event) {
        if (mc.player == null) return;

        // 本 tick 的移动包已经发出，服务端现在知道我们离地了，这时候再发滑翔指令才会被接受
        if (hopArmed && airborneTicks >= 1 && !mc.player.isGliding() && hasElytra()) {
            startGlide();
            hopArmed = false;
        }

        if (originalYaw != null) mc.player.setYaw(originalYaw);
        if (originalPitch != null) mc.player.setPitch(originalPitch);
    }

    @EventHandler
    private void onSend(PacketEvent.Send event) {
        if (flushing || !queueing || !queuePackets.get()) return;

        if (event.packet instanceof PlayerMoveC2SPacket || event.packet instanceof ClientCommandC2SPacket) {
            heldPackets.add(event.packet);
            event.cancel();

            if (heldPackets.size() >= 200) flushPackets();
        }
    }

    private void flushPackets() {
        queueing = false;
        if (heldPackets.isEmpty()) return;

        flushing = true;
        try {
            for (Packet<?> packet : heldPackets) {
                if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendPacket(packet);
            }
        } finally {
            heldPackets.clear();
            flushing = false;
        }
    }

    private void press(boolean forward, boolean jump, boolean sprint) {
        mc.options.forwardKey.setPressed(forward);
        mc.options.jumpKey.setPressed(jump);
        Input.setKeyState(mc.options.forwardKey, forward);
        Input.setKeyState(mc.options.jumpKey, jump);
        mc.player.setSprinting(sprint);
    }

    /** 潜行用按键状态而不是 setSneaking，避免姿态和服务端不同步。 */
    private void setSneak(boolean value) {
        mc.options.sneakKey.setPressed(value);
        Input.setKeyState(mc.options.sneakKey, value);
    }

    private boolean hasElytra() {
        return mc.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA);
    }

    /**
     * 显式发送 START_FALL_FLYING，再置本地滑翔标志。
     * 只调 startGliding() 的话封包要等 vanilla 在 tick 末尾自动发，服务端可能已经因为
     * 「你还在地上」而拒绝，于是客户端本地滑翔、服务端不认 → 回弹。原版 SLM 就是这么干的。
     */
    private void startGlide() {
        try {
            if (mc.getNetworkHandler() != null) {
                mc.getNetworkHandler().sendPacket(new ClientCommandC2SPacket(
                        mc.player,
                        ClientCommandC2SPacket.Mode.START_FALL_FLYING
                ));
            }
            mc.player.startGliding();
        } catch (Throwable ignored) {
        }
    }

    private void releaseInputs() {
        mc.options.forwardKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        Input.setKeyState(mc.options.forwardKey, false);
        Input.setKeyState(mc.options.jumpKey, false);
        Input.setKeyState(mc.options.sneakKey, false);
    }

    private boolean hasGroundBelow(double distance) {
        Box box = mc.player.getBoundingBox().expand(0.0, -distance, 0.0);

        int minX = MathHelper.floor(box.minX);
        int maxX = MathHelper.floor(box.maxX);
        int minY = MathHelper.floor(box.minY);
        int maxY = MathHelper.floor(box.maxY);
        int minZ = MathHelper.floor(box.minZ);
        int maxZ = MathHelper.floor(box.maxZ);

        BlockPos.Mutable pos = new BlockPos.Mutable();

        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.set(x, y, z);
                    if (!mc.world.getBlockState(pos).getCollisionShape(mc.world, pos).isEmpty()) return true;
                }
            }
        }

        return false;
    }

    private void initRoute() {
        double radians = Math.toRadians(mc.player.getYaw());
        Vec3d direction = new Vec3d(-Math.sin(radians), 0.0, Math.cos(radians)).normalize();

        routeDirection = direction;
        routeOrigin = new Vec3d(mc.player.getX(), Math.floor(mc.player.getY()), mc.player.getZ());
    }

    private boolean reachedDestination() {
        if (routeOrigin == null || routeDirection == null) return false;

        Vec3d target = Vec3d.ofCenter(destination.get());
        Vec3d player = new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());

        double targetAlong = target.subtract(routeOrigin).dotProduct(routeDirection);
        double playerAlong = player.subtract(routeOrigin).dotProduct(routeDirection);

        return playerAlong >= targetAlong;
    }

    private static float yawOf(Vec3d direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
    }

    /** 用无副作用移动模拟判断这一步会不会撞墙。 */
    private boolean isClearAt(float yaw) {
        return MovementSim.canMove(mc.player, directionFromYaw(yaw), 0.4);
    }

    /** 正前方被挡时，向两侧各 50 度内找第一个能走通的角度。 */
    private float avoidObstacle(float preferredYaw) {
        if (isClearAt(preferredYaw)) return preferredYaw;

        for (int offset = 10; offset <= 50; offset += 10) {
            if (isClearAt(preferredYaw + offset)) return preferredYaw + offset;
            if (isClearAt(preferredYaw - offset)) return preferredYaw - offset;
        }

        return preferredYaw;
    }

    /** 原地起跳后是否还有落脚空间（用于判断卡死）。 */
    private boolean canHopHere() {
        return MovementSim.canStepUp(mc.player, 1.0);
    }

    private static Vec3d directionFromYaw(float yaw) {
        double radians = Math.toRadians(yaw);
        return new Vec3d(-Math.sin(radians), 0.0, Math.cos(radians));
    }

    private static float axis(float currentYaw) {
        float nearest = Math.round(currentYaw / 45.0F) * 45.0F;

        while (nearest > 180.0F) nearest -= 360.0F;
        while (nearest < -180.0F) nearest += 360.0F;

        float diff = Math.abs(currentYaw - nearest);
        if (diff > 180.0F) diff = 360.0F - diff;

        return diff <= 10.0F ? nearest : currentYaw;
    }
}
