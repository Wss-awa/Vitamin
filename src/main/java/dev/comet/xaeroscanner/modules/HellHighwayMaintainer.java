package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.utils.BaritoneWalk;
import dev.comet.xaeroscanner.utils.Utils;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BlockListSetting;
import meteordevelopment.meteorclient.settings.BlockSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/**
 * 地狱高速维护：挖掉自身高度以及头顶 N 格内的挡路方块，按 S 型路线推进，并修复脚下地板。
 *
 * 步进分两段：Baritone 先走到目标方块附近，再由本模块潜行微调，精确落到方块正中心。
 */
public class HellHighwayMaintainer extends Module {

    public enum WalkMode {
        Baritone,
        按键;

        @Override
        public String toString() {
            return this == Baritone ? "Baritone 寻路" : "按键";
        }
    }

    /** S 型扫描的四个阶段，按顺序循环。 */
    private enum Phase {
        Left,
        ForwardA,
        Right,
        ForwardB
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgFloor = settings.createGroup("地板修复");
    private final SettingGroup sgWalk = settings.createGroup("移动方式");
    private final SettingGroup sgTarget = settings.createGroup("挖掘目标");

    // ---------------------------------------------------------------- 常规

    private final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
            .name("挖掘范围")
            .description("以玩家眼睛为球心、该距离内的方块才会被挖（原版交互距离是 4.5）。")
            .defaultValue(4.5)
            .range(1.0, 6.0)
            .sliderRange(2.0, 6.0)
            .build());

    private final Setting<Integer> height = sgGeneral.add(new IntSetting.Builder()
            .name("头顶高度")
            .description("从玩家脚下那一层开始，往上挖多少层（3 = 脚下那层 + 上面 3 层，共 4 层）。")
            .defaultValue(3)
            .range(0, 8)
            .sliderRange(0, 6)
            .build());

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
            .name("挖掘间隔")
            .description("每隔多少 tick 发一次挖掘包。0 = 每 tick 都发（最快）。")
            .defaultValue(0)
            .range(0, 20)
            .sliderRange(0, 10)
            .build());

    private final Setting<Boolean> silentRotate = sgGeneral.add(new BoolSetting.Builder()
            .name("静默旋转")
            .description("自动把视角转向目标方块并立即发包，服务器认可后再挖掘/放置。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> autoTool = sgGeneral.add(new BoolSetting.Builder()
            .name("自动换镐")
            .description("自动切到快捷栏里最好的一把镐。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> onlyExposed = sgGeneral.add(new BoolSetting.Builder()
            .name("只挖暴露面")
            .description("只挖至少有一面暴露在空气/液体里的方块，避免在实心墙里瞎挖。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> pauseWhenMoving = sgGeneral.add(new BoolSetting.Builder()
            .name("移动时暂停")
            .description("玩家水平速度超过阈值时暂停挖掘（挖掘进度会被服务端重置，纯浪费）。")
            .defaultValue(false)
            .build());

    private final Setting<Double> moveThreshold = sgGeneral.add(new DoubleSetting.Builder()
            .name("移动判定阈值")
            .description("水平速度超过该值（格/tick）就算在移动。走路约 0.2，潜行约 0.07。")
            .defaultValue(0.05)
            .range(0.01, 0.5)
            .sliderRange(0.01, 0.3)
            .visible(pauseWhenMoving::get)
            .build());

    private final Setting<Boolean> doubleMine = sgGeneral.add(new BoolSetting.Builder()
            .name("双挖")
            .description("同时挖两个方块：主目标正常挖掘，副目标用封包独立计时挖掘，两个方块各自收尾。")
            .defaultValue(false)
            .build());


    // ---------------------------------------------------------------- 地板修复

    private final Setting<Boolean> repairFloor = sgFloor.add(new BoolSetting.Builder()
            .name("修复脚下")
            .description("脚下不是目标方块时，自动挖掉并铺上目标方块（黑曜石）。")
            .defaultValue(true)
            .build());

    private final Setting<Block> floorBlock = sgFloor.add(new BlockSetting.Builder()
            .name("地板方块")
            .description("脚下要铺设的方块。")
            .defaultValue(Blocks.OBSIDIAN)
            .visible(repairFloor::get)
            .build());

    // ---------------------------------------------------------------- 移动方式

    private final Setting<Boolean> scanPattern = sgWalk.add(new BoolSetting.Builder()
            .name("S型扫描")
            .description("没有可挖目标时按 左→前→右→前 的 S 型路线走一格再检测。")
            .defaultValue(true)
            .build());

    private final Setting<WalkMode> walkMode = sgWalk.add(new EnumSetting.Builder<WalkMode>()
            .name("步进方式")
            .description("Baritone：用寻路走到目标方块；按键：直接模拟前进键。")
            .defaultValue(WalkMode.Baritone)
            .visible(scanPattern::get)
            .build());

    private final Setting<Integer> lateralStep = sgWalk.add(new IntSetting.Builder()
            .name("横向步长")
            .description("每次左移/右移多少格。")
            .defaultValue(1)
            .range(1, 8)
            .sliderRange(1, 4)
            .visible(scanPattern::get)
            .build());

    private final Setting<Integer> forwardStep = sgWalk.add(new IntSetting.Builder()
            .name("纵向步长")
            .description("每次前移多少格。")
            .defaultValue(1)
            .range(1, 8)
            .sliderRange(1, 4)
            .visible(scanPattern::get)
            .build());

    private final Setting<Integer> stepTimeout = sgWalk.add(new IntSetting.Builder()
            .name("步进超时")
            .description("Baritone 走这么久（tick）还没到附近就强制进入居中阶段。")
            .defaultValue(40)
            .range(10, 400)
            .sliderRange(20, 120)
            .visible(scanPattern::get)
            .build());

    private final Setting<Boolean> preciseCenter = sgWalk.add(new BoolSetting.Builder()
            .name("精确居中")
            .description("每次步进结束时潜行微调，走到目标方块的正中心（x+0.5, z+0.5）。")
            .defaultValue(true)
            .visible(scanPattern::get)
            .build());

    private final Setting<Boolean> axisSnap = sgWalk.add(new BoolSetting.Builder()
            .name("轴向对齐")
            .description("把开启时面朝的方向吸附到最近的正方向（正东/正西/正南/正北），避免斜着走导致偏移累积。")
            .defaultValue(true)
            .visible(scanPattern::get)
            .build());

    private final Setting<Boolean> debugOutput = sgWalk.add(new BoolSetting.Builder()
            .name("调试输出")
            .description("每 20 tick 在聊天栏打印当前步进状态和距离方块中心的偏差。")
            .defaultValue(false)
            .visible(scanPattern::get)
            .build());

    private final Setting<Boolean> blockBaritoneBreaking = sgWalk.add(new BoolSetting.Builder()
            .name("禁用Baritone挖掘")
            .description("开着的时候临时关掉 Baritone 的破坏/放置，避免它把要维护的高速挖坏（模块关闭后恢复）。")
            .defaultValue(true)
            .visible(() -> scanPattern.get() && walkMode.get() == WalkMode.Baritone)
            .build());

    // ---------------------------------------------------------------- 挖掘目标

    private final Setting<Boolean> obsidian = sgTarget.add(new BoolSetting.Builder()
            .name("黑曜石")
            .description("挖掘黑曜石。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> cryingObsidian = sgTarget.add(new BoolSetting.Builder()
            .name("哭泣的黑曜石")
            .description("挖掘哭泣的黑曜石。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> netherrack = sgTarget.add(new BoolSetting.Builder()
            .name("下界岩")
            .description("顺带挖下界岩（清通道用，不需要就关掉）。")
            .defaultValue(true)
            .build());

    private final Setting<List<Block>> extraBlocks = sgTarget.add(new BlockListSetting.Builder()
            .name("额外方块")
            .description("额外要挖的方块名单，可以自己往里加（默认已包含下界高速上常见的挡路方块）。")
            .defaultValue(
                    Blocks.NETHERRACK,
                    Blocks.BLACKSTONE,
                    Blocks.BASALT,
                    Blocks.SMOOTH_BASALT,
                    Blocks.SOUL_SAND,
                    Blocks.SOUL_SOIL,
                    Blocks.MAGMA_BLOCK,
                    Blocks.GLOWSTONE,
                    Blocks.GRAVEL,
                    Blocks.NETHER_BRICKS,
                    Blocks.NETHER_BRICK_FENCE,
                    Blocks.CRACKED_NETHER_BRICKS,
                    Blocks.CHISELED_NETHER_BRICKS,
                    Blocks.POLISHED_BLACKSTONE,
                    Blocks.POLISHED_BLACKSTONE_BRICKS,
                    Blocks.CHISELED_POLISHED_BLACKSTONE,
                    Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS,
                    Blocks.GILDED_BLACKSTONE,
                    Blocks.SHROOMLIGHT,
                    Blocks.OBSIDIAN,
                    Blocks.CRYING_OBSIDIAN
            )
            .build());

    private final Setting<Boolean> anyBreakable = sgTarget.add(new BoolSetting.Builder()
            .name("挖所有可破坏方块")
            .description("范围内所有生存能挖掉的方块都挖（自动排除硬度小于 0 的基岩、屏障、末地传送门框架等）。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> protectContainers = sgTarget.add(new BoolSetting.Builder()
            .name("保护容器")
            .description("不挖箱子、末影箱、潜影盒、木桶、熔炉等容器，避免误毁储物。")
            .defaultValue(true)
            .build());

    // ---------------------------------------------------------------- 状态

    private BlockPos target;
    private Direction side = Direction.UP;
    private boolean breaking;
    private int timer;
    private int toolSlot = -1;

    private double forwardX;
    private double forwardZ;

    private Phase phase = Phase.Left;
    private boolean stepping;
    private BlockPos stepGoal;
    private int stepTimer;
    private boolean baritonePhase;
    private int centerTimer;
    private boolean tapOn;

    private boolean[] baritoneSettings;
    private boolean warnedNoBaritone;
    private boolean warnedNoFloorBlock;
    private int debugTimer;

    /** 两次点击之间的停顿：2.7 秒 = 54 tick。 */
    private static final int CLICK_PAUSE_TICKS = 54;

    private BlockPos secondTarget;
    private Direction secondSide = Direction.UP;
    private int clickPhase;
    private int clickCooldown;

    public HellHighwayMaintainer() {
        super(XaeroScannerAddon.CATEGORY, "地狱高速维护", "自动挖掉自身高度以及头顶 N 格内的黑曜石，按 S 型路线推进，并修复脚下地板。");
    }

    @Override
    public void onActivate() {
        target = null;
        breaking = false;
        timer = 0;
        toolSlot = -1;
        secondTarget = null;
        clickPhase = 0;
        clickCooldown = 0;

        phase = Phase.Left;
        stepping = false;
        stepGoal = null;
        stepTimer = 0;
        baritonePhase = false;
        centerTimer = 0;
        tapOn = false;
        debugTimer = 0;

        baritoneSettings = null;
        warnedNoBaritone = false;
        warnedNoFloorBlock = false;

        lockDirection();

        if (scanPattern.get() && walkMode.get() == WalkMode.Baritone) {
            if (!safeBaritoneAvailable()) {
                if (!warnedNoBaritone) {
                    warnedNoBaritone = true;
                    warning("未检测到 Baritone，已改为按键步进。");
                }
            } else if (blockBaritoneBreaking.get()) {
                try {
                    baritoneSettings = BaritoneWalk.disableBreakAndPlace();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void onDeactivate() {
        finishStep();

        try {
            if (baritoneSettings != null) BaritoneWalk.restore(baritoneSettings);
        } catch (Throwable ignored) {
        }

        baritoneSettings = null;

        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        if (breaking) InvUtils.swapBack();

        breaking = false;
        target = null;
        toolSlot = -1;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;

        if (timer > 0) {
            timer--;
            return;
        }

        // 脚下地板优先：没铺好之前不推进，避免踩空
        if (!stepping && repairFloor.get() && repairFloorTick()) return;

        // 移动时不挖掘：只处理步进
        if (pauseWhenMoving.get() && isMoving()) {
            stopBreaking();

            if (scanPattern.get()) {
                if (stepping) tickStep();
                else startNextStep();
            }

            return;
        }

        BlockPos next = findTarget();

        if (next != null) {
            if (stepping) finishStep();

            if (!next.equals(target)) {
                stopBreaking();
                target = next;
                side = bestSide(next);
            }

            if (autoTool.get()) selectTool();

            // 双挖：只走交替点击，不再额外点主目标
            if (doubleMine.get()) {
                mineAlternating(target);
                return;
            }

            Vec3d hit = Vec3d.ofCenter(target).add(Vec3d.of(side.getVector()).multiply(0.5));

            if (silentRotate.get()) {
                double[] rotations = calculate(hit);
                Rotations.rotate(rotations[0], rotations[1], 50, () -> breakBlock(target));
            } else {
                breakBlock(target);
            }

            return;
        }

        stopBreaking();

        if (!scanPattern.get()) return;

        if (stepping) {
            tickStep();
        } else {
            startNextStep();
        }

        if (debugOutput.get() && ++debugTimer >= 20) {
            debugTimer = 0;
            debugState();
        }
    }

    // ---------------------------------------------------------------- 方向与 S 型扫描

    /** 记录开启模块时面朝的方向，可选吸附到正方向。 */
    private void lockDirection() {
        if (mc.player == null) return;

        double radians = Math.toRadians(mc.player.getYaw());
        double fx = -Math.sin(radians);
        double fz = Math.cos(radians);

        if (axisSnap.get()) {
            if (Math.abs(fx) >= Math.abs(fz)) {
                fx = Math.signum(fx);
                fz = 0.0;
            } else {
                fx = 0.0;
                fz = Math.signum(fz);
            }
        }

        forwardX = fx;
        forwardZ = fz;
    }

    /** 按 左→前→右→前 的顺序推进一格。 */
    private void startNextStep() {
        if (mc.player == null) return;

        Phase current = phase;

        phase = switch (current) {
            case Left -> Phase.ForwardA;
            case ForwardA -> Phase.Right;
            case Right -> Phase.ForwardB;
            case ForwardB -> Phase.Left;
        };

        int dx;
        int dz;

        switch (current) {
            case Left -> {
                dx = (int) Math.round(forwardZ * lateralStep.get());
                dz = (int) Math.round(-forwardX * lateralStep.get());
            }
            case Right -> {
                dx = (int) Math.round(-forwardZ * lateralStep.get());
                dz = (int) Math.round(forwardX * lateralStep.get());
            }
            default -> {
                dx = (int) Math.round(forwardX * forwardStep.get());
                dz = (int) Math.round(forwardZ * forwardStep.get());
            }
        }

        if (dx == 0 && dz == 0) return;

        // 用当前方块坐标作为基准（此时应当已经在某个方块中心）
        BlockPos base = mc.player.getBlockPos();
        stepGoal = base.add(dx, 0, dz);

        stepping = true;
        stepTimer = 0;
        centerTimer = 0;
        tapOn = false;

        baritonePhase = useBaritone();

        if (baritonePhase) {
            try {
                BaritoneWalk.walkToBlock(stepGoal.getX(), stepGoal.getY(), stepGoal.getZ());
            } catch (Throwable ignored) {
            }
        }
    }

    private void tickStep() {
        if (mc.player == null || stepGoal == null) {
            finishStep();
            return;
        }

        stepTimer++;

        if (baritonePhase) {
            boolean pathing = stepTimer <= 10;

            if (!pathing) {
                try {
                    pathing = BaritoneWalk.isPathing();
                } catch (Throwable ignored) {
                }
            }

            if (pathing && stepTimer <= stepTimeout.get()) return;

            try {
                BaritoneWalk.stop();
            } catch (Throwable ignored) {
            }

            baritonePhase = false;
            centerTimer = 0;
        }

        centerTimer++;

        boolean centered = preciseCenter.get() ? centerAdjust(stepGoal) : nearCenter(stepGoal, 0.25);

        // 居中阶段单独给时间，超时就先走下一步，避免卡死
        if (centered || centerTimer > 60) {
            finishStep();
        }
    }

    /** 潜行 + 单 tick 点动，逐步贴到方块正中心。 */
    private boolean centerAdjust(BlockPos goal) {
        if (mc.player == null || mc.options == null) return true;

        double dx = (goal.getX() + 0.5) - mc.player.getX();
        double dz = (goal.getZ() + 0.5) - mc.player.getZ();

        double tolerance = 0.08;

        if (Math.abs(dx) <= tolerance && Math.abs(dz) <= tolerance) {
            releaseMovementKeys();

            Vec3d velocity = mc.player.getVelocity();
            if (Math.abs(velocity.x) > 0.02 || Math.abs(velocity.z) > 0.02) {
                mc.player.setVelocity(0.0, velocity.y, 0.0);
            }

            return true;
        }

        // 点动：按一 tick 松一 tick，避免惯性冲过头
        if (tapOn) {
            releaseMovementKeys();
            tapOn = false;
            return false;
        }

        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        mc.player.setYaw(yaw);

        Utils.setPressed(mc.options.sneakKey, true);
        Utils.setPressed(mc.options.forwardKey, true);
        tapOn = true;

        return false;
    }

    private boolean nearCenter(BlockPos pos, double tolerance) {
        if (mc.player == null) return false;

        double dx = (pos.getX() + 0.5) - mc.player.getX();
        double dz = (pos.getZ() + 0.5) - mc.player.getZ();

        return Math.abs(dx) <= tolerance && Math.abs(dz) <= tolerance;
    }

    private void releaseMovementKeys() {
        if (mc.options != null) {
            Utils.setPressed(mc.options.forwardKey, false);
            Utils.setPressed(mc.options.sneakKey, false);
        }
    }

    private void finishStep() {
        releaseMovementKeys();

        if (stepping && useBaritone()) {
            try {
                BaritoneWalk.stop();
            } catch (Throwable ignored) {
            }
        }

        stepping = false;
        baritonePhase = false;
        stepGoal = null;
        stepTimer = 0;
        centerTimer = 0;
        tapOn = false;
    }

    private boolean useBaritone() {
        return walkMode.get() == WalkMode.Baritone && safeBaritoneAvailable();
    }

    private boolean safeBaritoneAvailable() {
        try {
            return BaritoneWalk.available();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void debugState() {
        if (mc.player == null) return;

        String goal = stepGoal == null ? "-" : stepGoal.getX() + "," + stepGoal.getZ();

        double dx = stepGoal == null ? 0 : (stepGoal.getX() + 0.5) - mc.player.getX();
        double dz = stepGoal == null ? 0 : (stepGoal.getZ() + 0.5) - mc.player.getZ();

        info("步进: 阶段=%s 目标=%s 偏差=(%.3f, %.3f) 位置=(%.3f, %.3f)",
                phase, goal, dx, dz, mc.player.getX(), mc.player.getZ());
    }

    // ---------------------------------------------------------------- 地板修复

    private boolean repairFloorTick() {
        if (mc.player == null || mc.world == null) return false;

        BlockPos below = mc.player.getBlockPos().down();
        BlockState state = mc.world.getBlockState(below);

        if (state.isOf(floorBlock.get())) return false;

        if (state.isAir() || state.isReplaceable()) {
            return placeFloor(below);
        }

        if (state.getHardness(mc.world, below) < 0.0F) return false;

        side = Direction.UP;
        target = below;

        if (autoTool.get()) selectTool();

        Vec3d hit = Vec3d.ofCenter(below).add(0.0, 0.5, 0.0);

        if (silentRotate.get()) {
            double[] rotations = calculate(hit);
            Rotations.rotate(rotations[0], rotations[1], 50, () -> breakBlock(below));
        } else {
            breakBlock(below);
        }

        return true;
    }

    private boolean placeFloor(BlockPos pos) {
        FindItemResult item = InvUtils.findInHotbar(floorBlock.get().asItem());

        if (!item.found()) {
            if (!warnedNoFloorBlock) {
                warnedNoFloorBlock = true;
                warning("快捷栏里没有 " + floorBlock.get().getName().getString() + "，无法修复脚下。");
            }

            return false;
        }

        BlockUtils.place(pos, item, silentRotate.get(), 50);
        return true;
    }

    // ---------------------------------------------------------------- 挖掘

    private void breakBlock(BlockPos pos) {
        if (mc.player == null || mc.interactionManager == null || mc.world == null) return;
        if (!isTarget(pos, mc.world.getBlockState(pos))) return;

        mc.interactionManager.updateBlockBreakingProgress(pos, side);
        mc.player.swingHand(Hand.MAIN_HAND);

        breaking = true;
        if (delay.get() > 0) timer = delay.get();
    }

    /**
     * 双挖：纯模拟点击，在两个方块之间交替点击。
     * 不开封包、不做计时，就是每 tick 对其中一个方块发一次普通挖掘指令。
     */
    private void mineAlternating(BlockPos primary) {
        if (mc.player == null || mc.world == null) return;

        if (secondTarget != null
                && (secondTarget.equals(primary) || !isTarget(secondTarget, mc.world.getBlockState(secondTarget)))) {
            secondTarget = null;
        }

        if (secondTarget == null) {
            secondTarget = findSecondTarget(primary);
            if (secondTarget != null) secondSide = bestSide(secondTarget);
        }

        // 停顿期间什么都不点
        if (clickCooldown > 0) {
            clickCooldown--;

            if (debugOutput.get() && ++debugTimer >= 10) {
                debugTimer = 0;
                info("双挖: 停顿中 剩余=%d tick 副目标=%s", clickCooldown, describe(secondTarget));
            }

            return;
        }

        // 没有第二个目标就只反复点主目标（点一下就进入停顿）
        if (secondTarget == null) {
            clickBlock(primary, side);
            clickCooldown = CLICK_PAUSE_TICKS;
            return;
        }

        // 第一下点主目标，第二下点副目标，然后停顿 2.7 秒
        if (clickPhase == 0) {
            clickBlock(primary, side);
            clickPhase = 1;

            if (debugOutput.get()) info("双挖: 点击主目标 %s", describe(primary));
        } else {
            clickBlock(secondTarget, secondSide);
            clickPhase = 0;
            clickCooldown = CLICK_PAUSE_TICKS;

            if (debugOutput.get()) {
                info("双挖: 点击副目标 %s，停顿 %d tick", describe(secondTarget), CLICK_PAUSE_TICKS);
            }
        }
    }

    private String describe(BlockPos pos) {
        return pos == null ? "-" : pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /** 转向方块并点击一下。 */
    private void clickBlock(BlockPos pos, Direction direction) {
        if (mc.player == null || mc.world == null) return;
        if (!isTarget(pos, mc.world.getBlockState(pos))) return;

        Vec3d hit = Vec3d.ofCenter(pos).add(Vec3d.of(direction.getVector()).multiply(0.5));

        if (silentRotate.get()) {
            double[] rotations = calculate(hit);
            Rotations.rotate(rotations[0], rotations[1], 50, () -> doClick(pos, direction));
        } else {
            doClick(pos, direction);
        }
    }

    private void doClick(BlockPos pos, Direction direction) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (!isTarget(pos, mc.world.getBlockState(pos))) return;

        mc.interactionManager.updateBlockBreakingProgress(pos, direction);
        mc.player.swingHand(Hand.MAIN_HAND);

        breaking = true;
        if (delay.get() > 0) timer = delay.get();
    }

    /** 在挖掘范围里找第二个目标（排除主目标）。 */
    private BlockPos findSecondTarget(BlockPos primary) {
        if (mc.player == null || mc.world == null) return null;

        BlockPos feet = mc.player.getBlockPos();
        Vec3d eye = mc.player.getEyePos();
        double maxDistance = range.get() * range.get();

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        int r = (int) Math.ceil(range.get());

        for (int dy = 0; dy <= height.get(); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = feet.add(dx, dy, dz);

                    if (primary != null && pos.equals(primary)) continue;
                    if (!isTarget(pos, mc.world.getBlockState(pos))) continue;

                    double distance = eye.squaredDistanceTo(Vec3d.ofCenter(pos));
                    if (distance > maxDistance) continue;
                    if (distance >= bestDistance) continue;

                    if (onlyExposed.get() && !isExposed(pos)) continue;

                    best = pos;
                    bestDistance = distance;
                }
            }
        }

        return best;
    }


    private boolean isMoving() {
        if (mc.player == null) return false;

        Vec3d velocity = mc.player.getVelocity();
        double threshold = moveThreshold.get();

        return velocity.x * velocity.x + velocity.z * velocity.z > threshold * threshold;
    }

    private void stopBreaking() {
        if (breaking && mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();

        breaking = false;
        target = null;

        secondTarget = null;
    }

    private BlockPos findTarget() {
        if (mc.player == null || mc.world == null) return null;

        BlockPos feet = mc.player.getBlockPos();
        Vec3d eye = mc.player.getEyePos();
        double maxDistance = range.get() * range.get();

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;

        int r = (int) Math.ceil(range.get());

        for (int dy = 0; dy <= height.get(); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = feet.add(dx, dy, dz);

                    if (!isTarget(pos, mc.world.getBlockState(pos))) continue;

                    double distance = eye.squaredDistanceTo(Vec3d.ofCenter(pos));
                    if (distance > maxDistance) continue;
                    if (distance >= bestDistance) continue;

                    if (onlyExposed.get() && !isExposed(pos)) continue;

                    best = pos;
                    bestDistance = distance;
                }
            }
        }

        return best;
    }

    private boolean isTarget(BlockPos pos, BlockState state) {
        Block block = state.getBlock();

        if (protectContainers.get() && isContainer(block)) return false;

        if (block == Blocks.OBSIDIAN) return obsidian.get();
        if (block == Blocks.CRYING_OBSIDIAN) return cryingObsidian.get();
        if (block == Blocks.NETHERRACK) return netherrack.get();

        if (extraBlocks.get().contains(block)) return true;

        if (anyBreakable.get()) {
            if (mc.world == null) return false;
            if (!state.getFluidState().isEmpty()) return false;

            return state.getHardness(mc.world, pos) >= 0.0F;
        }

        return false;
    }

    private boolean isContainer(Block block) {
        if (block instanceof ShulkerBoxBlock) return true;

        return block == Blocks.CHEST
                || block == Blocks.TRAPPED_CHEST
                || block == Blocks.ENDER_CHEST
                || block == Blocks.BARREL
                || block == Blocks.FURNACE
                || block == Blocks.BLAST_FURNACE
                || block == Blocks.SMOKER
                || block == Blocks.DISPENSER
                || block == Blocks.DROPPER
                || block == Blocks.HOPPER
                || block == Blocks.CRAFTER;
    }

    private boolean isExposed(BlockPos pos) {
        if (mc.world == null) return false;

        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.offset(direction);
            if (mc.world.getBlockState(neighbor).isAir()) return true;
            if (!mc.world.getFluidState(neighbor).isEmpty()) return true;
        }

        return false;
    }

    private Direction bestSide(BlockPos pos) {
        if (mc.player == null || mc.world == null) return Direction.UP;

        Vec3d eye = mc.player.getEyePos();
        Direction best = Direction.UP;
        double bestDistance = Double.MAX_VALUE;

        for (Direction direction : Direction.values()) {
            BlockPos neighbor = pos.offset(direction);
            boolean open = mc.world.getBlockState(neighbor).isAir()
                    || !mc.world.getFluidState(neighbor).isEmpty();

            if (!open) continue;

            Vec3d face = Vec3d.ofCenter(pos).add(Vec3d.of(direction.getVector()).multiply(0.5));
            double distance = eye.squaredDistanceTo(face);

            if (distance < bestDistance) {
                bestDistance = distance;
                best = direction;
            }
        }

        return best;
    }

    private void selectTool() {
        if (mc.player == null) return;

        ItemStack held = mc.player.getMainHandStack();
        if (isPickaxe(held)) {
            toolSlot = mc.player.getInventory().getSelectedSlot();
            return;
        }

        int bestSlot = -1;
        int bestScore = -1;

        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            int score = pickaxeScore(stack);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }

        if (bestSlot < 0 || bestSlot == mc.player.getInventory().getSelectedSlot()) return;

        InvUtils.swap(bestSlot, true);
        toolSlot = bestSlot;
    }

    private boolean isPickaxe(ItemStack stack) {
        return pickaxeScore(stack) > 0;
    }

    private int pickaxeScore(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        if (stack.isOf(Items.NETHERITE_PICKAXE)) return 5;
        if (stack.isOf(Items.DIAMOND_PICKAXE)) return 4;
        if (stack.isOf(Items.IRON_PICKAXE)) return 3;
        if (stack.isOf(Items.STONE_PICKAXE)) return 2;
        if (stack.isOf(Items.GOLDEN_PICKAXE)) return 1;
        if (stack.isOf(Items.WOODEN_PICKAXE)) return 1;

        return 0;
    }

    private double[] calculate(Vec3d target) {
        if (mc.player == null) return new double[]{0, 0};

        Vec3d eye = mc.player.getEyePos();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;

        double horizontal = Math.sqrt(dx * dx + dz * dz);

        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
        double pitch = -Math.toDegrees(Math.atan2(dy, horizontal));

        return new double[]{yaw, pitch};
    }
}
