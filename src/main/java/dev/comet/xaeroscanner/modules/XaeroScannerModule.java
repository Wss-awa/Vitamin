package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.nav.ElytraNavigator;
import dev.comet.xaeroscanner.scan.FitResult;
import dev.comet.xaeroscanner.scan.LineFitter;
import dev.comet.xaeroscanner.scan.XaeroPlusSource;
import dev.comet.xaeroscanner.utils.BaritoneWalk;
import dev.comet.xaeroscanner.utils.RstBridge;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.ColorSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.RegistryKey;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeKeys;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 移植自 SLM (SlimefunHelper) 的 me.matl114.hacks.modules.survival.XaeroMapScanner。
 *
 * 原理：读取 XaeroPlus 的「熔岩柱区块」「新区块」「反相新区块」三套高亮缓存，
 * 用一条直线把「新区块」和「熔岩柱区块−新区块」分开，取直线的切向作为行进方向，
 * 然后把目标点交给 Baritone 的鞘翅进程自动飞行，同时在世界里画一条指示线。
 */
public class XaeroScannerModule extends Module {

    public enum Mode {
        熔岩柱;

        @Override
        public String toString() {
            return "熔岩柱";
        }
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Integer> chunkRange = sgGeneral.add(new IntSetting.Builder()
            .name("扫描半径")
            .description("扫描半径（区块数）。")
            .defaultValue(24)
            .range(0, 36)
            .sliderRange(0, 36)
            .build());

    private final Setting<Integer> rescheduleRange = sgGeneral.add(new IntSetting.Builder()
            .name("重规划距离")
            .description("重新规划目标的距离（区块数）。")
            .defaultValue(8)
            .range(0, 36)
            .sliderRange(0, 36)
            .build());

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("扫描模式")
            .description("扫描模式。")
            .defaultValue(Mode.熔岩柱)
            .build());

    private final Setting<Boolean> useInverseNewChunks = sgGeneral.add(new BoolSetting.Builder()
            .name("反算新区块")
            .description("把 LiquidInverseNewChunks 的数据也算作新区块。")
            .defaultValue(false)
            .visible(() -> mode.get() == Mode.熔岩柱)
            .build());

    private final Setting<Double> newChunkRatio = sgGeneral.add(new DoubleSetting.Builder()
            .name("新区块比例")
            .description("新区块占比低于此比例时认为已经越过边界。")
            .defaultValue(0.25)
            .range(0.0, 1.0)
            .sliderRange(0.0, 1.0)
            .build());

    private final Setting<Boolean> render = sgGeneral.add(new BoolSetting.Builder()
            .name("渲染指示线")
            .description("画出拟合出的行进方向。")
            .defaultValue(true)
            .build());

    private final Setting<SettingColor> renderColor = sgGeneral.add(new ColorSetting.Builder()
            .name("指示线颜色")
            .description("指示线颜色。")
            .defaultValue(new SettingColor(255, 0, 0, 255))
            .build());

    // ---------------------------------------------------------------- 补给联动

    private final SettingGroup sgSupply = settings.createGroup("补给联动");

    public enum SupplyMode {
        鞘翅模式,
        XP模式,
        无尽鞘翅模式;

        public String taskType() {
            return switch (this) {
                case 鞘翅模式 -> "ELYTRA";
                case XP模式 -> "EXP_BOTTLE";
                case 无尽鞘翅模式 -> "INFINITY_ELYTRA";
            };
        }
    }

    private final Setting<Boolean> linkAutoSupply = sgSupply.add(new BoolSetting.Builder()
            .name("联动无人驾驶")
            .description("追踪途中物资不足时：暂停追踪 → Baritone 安全降落 → 无人驾驶补给 → 恢复原追踪目标。触发条件与补给内容与 RST 相同。")
            .defaultValue(false)
            .build());

    private final Setting<SupplyMode> supplyMode = sgSupply.add(new EnumSetting.Builder<SupplyMode>()
            .name("补给模式")
            .description("交给无人驾驶时使用的模式（决定 RST 补给的烟花目标量与拿取的物资）。")
            .defaultValue(SupplyMode.XP模式)
            .visible(linkAutoSupply::get)
            .build());

    private FitResult result;
    private Vec3d lastDirection;
    private Double lastSignedDistance;
    private BlockPos lastGoal;
    private ChunkPos lastChunk;

    /** 诊断用：最近一次扫描到的区块数量。 */
    private int lavaCount;
    private int newCount;
    private int warnTimer = 100;

    /** 联动补给阶段：NONE=空闲，LANDING=降落中，SUPPLYING=无人驾驶补给中。 */
    private enum ResupplyPhase { NONE, LANDING, SUPPLYING, REPAIRING }

    private ResupplyPhase resupplyPhase = ResupplyPhase.NONE;
    private boolean sawSupply;
    private int resupplyTimer;
    private int groundTicks;
    private Object[] landingBackup;

    /** RST 修复流程状态。 */
    private boolean pendingRepair;
    private int repairTries;
    private int repairDelay;
    private int repairSlot = -1;

    public XaeroScannerModule() {
        super(XaeroScannerAddon.CATEGORY, "自动路径追踪",
                "扫描 XaeroPlus 的新区块/熔岩柱边界，并驱动 Baritone 鞘翅沿边界飞行。");
    }

    @Override
    public void onActivate() {
        resetAll();

        if (!XaeroPlusSource.isAvailable()) {
            error("未找到 XaeroPlus（需要世界地图 + XaeroPlus）。");
            toggle();
            return;
        }
        if (!ElytraNavigator.isAvailable()) {
            error("未找到带鞘翅进程的 Baritone。");
            toggle();
            return;
        }

        List<String> turnedOn = XaeroPlusSource.enableCaches();
        if (!turnedOn.isEmpty()) {
            info("已自动打开 XaeroPlus: {}", String.join(" 和 ", turnedOn));
        }

        if (Boolean.FALSE.equals(XaeroPlusSource.cachesEnabled())) {
            warning("XaeroPlus 的 Lava Columns / Liquid New Chunks 打不开，缓存会一直是空的。");
            warning("请手动到 XaeroPlus 设置里启用这两个模块。");
        }

        if (!wearingElytra()) {
            warning("没穿鞘翅，Baritone 的鞘翅进程不会动。");
        }

        info("开始扫描。");
    }

    @Override
    public void onDeactivate() {
        if (resupplyPhase == ResupplyPhase.SUPPLYING) {
            RstBridge.cancel();
        }

        if (resupplyPhase == ResupplyPhase.LANDING) {
            BaritoneWalk.endEmergencyLand(landingBackup);
        }

        resupplyPhase = ResupplyPhase.NONE;
        pendingRepair = false;
        repairTries = 0;
        repairSlot = -1;

        resetAll();
        ElytraNavigator.cancel();

        List<String> turnedOff = XaeroPlusSource.disableCaches();
        if (!turnedOff.isEmpty()) {
            info("已自动关闭 XaeroPlus: {}", String.join(" 和 ", turnedOff));
        }
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        if (!XaeroPlusSource.isAvailable() || !ElytraNavigator.isAvailable()) {
            toggle();
            return;
        }

        // 补给联动：降落 / 补给进行中就先处理，暂停追踪
        if (resupplyPhase != ResupplyPhase.NONE) {
            tickResupply();
            return;
        }

        if (linkAutoSupply.get() && shouldResupply()) {
            beginResupply();
            return;
        }

        BlockPos destination = ElytraNavigator.currentDestination();
        if (!Objects.equals(destination, lastGoal)) {
            lastGoal = destination;
            resetGoal();
        }

        ChunkPos chunkPos = mc.player.getChunkPos();
        if (lastGoal == null || lastChunk == null || chunkDist2(lastChunk, chunkPos) > sq(rescheduleRange.get())) {
            lastChunk = chunkPos;

            BlockPos goal = tickGoal(lastGoal, chunkPos);
            if (!Objects.equals(goal, lastGoal)) {
                lastGoal = goal;
                if (goal != null) ElytraNavigator.setDestination(goal);
            }
        }

        // 两个数据集都空时，说明 XaeroPlus 缓存还没被填充（模块没开 / 还没飞过）
        if (result == null && lavaCount == 0 && newCount == 0 && --warnTimer <= 0) {
            warnTimer = 600;
            warning("扫描结果为空：确认 XaeroPlus 的 Lava Columns / Liquid New Chunks 已开启，");
            warning("并且在这个维度里飞一段距离让缓存填充后再试。");
        }
    }

    // ---------------------------------------------------------------- 补给联动

    /** 鞘翅耐久或烟花不足时返回 true。 */
    /**
     * 触发条件完全照抄 RST 的 SupplyTask.supplyTask：
     *
     *   鞘翅模式:      烟花需补到 1344 组、背包里还要有 5 把"耐久3 + 完好"的鞘翅
     *   XP 模式:       烟花需补到 1472、附魔之瓶需补到 192
     *   无尽鞘翅模式:  烟花需补到 1664
     *   另外：快捷栏 3/4 必须有图腾（RST 的判断式）、5 号槽必须带着所选食物且 > 18 个
     */
    private boolean shouldResupply() {
        if (mc.player == null) return false;
        if (!RstBridge.available()) return false;
        if (RstBridge.isRunning()) return false;      // RST 正在跑就别抢

        int fireworks = rstFireworkCount();

        int fireworkNeed;
        int itemNeed;

        switch (supplyMode.get()) {
            case 鞘翅模式 -> {
                fireworkNeed = Math.max(1344 - fireworks, 0) / 64;
                itemNeed = 5 - rstElytraCount();
            }
            case XP模式 -> {
                fireworkNeed = Math.max(1472 - fireworks, 0) / 64;
                itemNeed = (int) Math.ceil(Math.max(192 - rstXpCount(), 0) / 64.0);
            }
            default -> { // 无尽鞘翅模式
                fireworkNeed = Math.max(1664 - fireworks, 0) / 64;
                itemNeed = 0;
            }
        }

        boolean needSupply = fireworkNeed != 0 || itemNeed != 0 || !rstHasFood() || !rstHasTotem();

        // RST 的耐久检查
        if (needsRepair()) return true;

        if (supplyMode.get() == SupplyMode.鞘翅模式 && totalElytraRemaining() < 40) return true;

        return needSupply;
    }

    /** RST RepairElytra 的触发：XP 模式 + 下界荒地 + 穿戴鞘翅剩余耐久 < 40。 */
    private boolean needsRepair() {
        if (supplyMode.get() != SupplyMode.XP模式) return false;
        if (!isNetherWastes()) return false;

        ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);

        return chest.isOf(Items.ELYTRA)
                && chest.getMaxDamage() > 0
                && chest.getDamage() > chest.getMaxDamage() - 40;
    }

    /** RST ElytraChecker：背包里所有鞘翅剩余耐久之和 < 40 → "鞘翅耐久低，准备降落"。 */
    private int totalElytraRemaining() {
        if (mc.player == null) return 999;

        int total = 0;

        for (int i = 0; i < 41; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);

            if (stack.isOf(Items.ELYTRA)) total += stack.getMaxDamage() - stack.getDamage();
        }

        return total;
    }

    private boolean isNetherWastes() {
        if (mc.world == null || mc.player == null) return false;

        return mc.world.getBiome(mc.player.getBlockPos()).matchesKey(BiomeKeys.NETHER_WASTES);
    }

    /** RST 的 FireworkSupplyChecker：只数背包 9..35 格的烟花。 */
    private int rstFireworkCount() {
        if (mc.player == null) return 0;

        int count = 0;

        for (int i = 9; i < 36; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.FIREWORK_ROCKET)) count += stack.getCount();
        }

        return count;
    }

    /** RST 的 ElytraSupplyChecker(isXP=true)：只数 9..35 格的附魔之瓶。 */
    private int rstXpCount() {
        if (mc.player == null) return 0;

        int count = 0;

        for (int i = 9; i < 36; i++) {
            var stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(Items.EXPERIENCE_BOTTLE)) count += stack.getCount();
        }

        return count;
    }

    /** RST 的 ElytraSupplyChecker(isXP=false)：9..35 格里"耐久3 且 损坏值 ≤ 15"的鞘翅数量。 */
    private int rstElytraCount() {
        if (mc.player == null) return 0;

        int count = 0;

        for (int i = 9; i < 36; i++) {
            var stack = mc.player.getInventory().getStack(i);

            if (stack.isOf(Items.ELYTRA)
                    && stack.getDamage() <= 15
                    && unbreakingLevel(stack) >= 3) {
                count += stack.getCount();
            }
        }

        return count;
    }

    private int unbreakingLevel(net.minecraft.item.ItemStack stack) {
        try {
            var enchantments = stack.getEnchantments();

            for (var entry : enchantments.getEnchantments()) {
                if (entry.matchesKey(net.minecraft.enchantment.Enchantments.UNBREAKING)) {
                    return enchantments.getLevel(entry);
                }
            }

            return 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** RST 判断式里的烟花目标量。 */
    private int fireworkTarget() {
        return switch (supplyMode.get()) {
            case 鞘翅模式 -> 1344;
            case XP模式 -> 1472;
            default -> 1664;
        };
    }

    /** RST 的判断式原样照抄：3 号槽是图腾，或者 4 号槽不是图腾。 */
    private boolean rstHasTotem() {
        if (mc.player == null) return true;

        var inv = mc.player.getInventory();

        return inv.getStack(3).isOf(Items.TOTEM_OF_UNDYING)
                || !inv.getStack(4).isOf(Items.TOTEM_OF_UNDYING);
    }

    /** RST 的判断式：5 号槽必须是"所选食物"且数量 > 18。 */
    private boolean rstHasFood() {
        if (mc.player == null) return true;

        Object food = RstBridge.foodItem();
        if (food == null) return true;   // 读不到 RST 的食物列表时不拦

        var stack = mc.player.getInventory().getStack(5);

        return stack.getItem() == food && stack.getCount() > 18;
    }

    /** 触发联动：先停追踪，若在空中则让 Baritone 安全降落，落地后再启动 RST 补给。 */
    private void beginResupply() {
        resupplyTimer = 0;
        sawSupply = false;
        groundTicks = 0;
        pendingRepair = needsRepair();

        int fireworks = rstFireworkCount();

        String summary = pendingRepair
                ? String.format("鞘翅剩余耐久 %d（RST 阈值 < 40）", wornElytraRemaining())
                : String.format("烟花 %d / 目标 %d", fireworks, fireworkTarget());

        if (isGrounded()) {
            warning("%s，暂停追踪。", summary);

            try {
                ElytraNavigator.cancel();
            } catch (Throwable ignored) {
            }

            afterLanded();
            return;
        }

        warning("%s，暂停追踪，等待安全降落…", summary);

        resupplyPhase = ResupplyPhase.LANDING;

        try {
            // 保持 Baritone 鞘翅进程在跑，同时允许紧急降落并把"留几个烟花才降落"阈值拉到最大，
            // 让它立刻自己找安全地点降落
            landingBackup = BaritoneWalk.beginEmergencyLand(99999);
        } catch (Throwable ignored) {
            // 设置失败也照样等落地
        }
    }

    /** 落地后：停 Baritone、起 RST 补给任务。 */
    private void startSupplyNow() {
        try {
            BaritoneWalk.stop();
        } catch (Throwable ignored) {
        }

        resupplyPhase = ResupplyPhase.SUPPLYING;
        sawSupply = false;
        resupplyTimer = 0;

        int px = (int) Math.floor(mc.player.getX());
        int pz = (int) Math.floor(mc.player.getZ());

        try {
            RstBridge.startTask(supplyMode.get().taskType(), false, false, px, pz);
        } catch (Throwable e) {
            resupplyPhase = ResupplyPhase.NONE;
            warning("启动补给失败：%s", e.getClass().getSimpleName());
            resumeTracking();
        }
    }

    /** 联动流程：LANDING 等落地 → SUPPLYING 等补给结束 → 恢复追踪。 */
    private void tickResupply() {
        resupplyTimer++;

        switch (resupplyPhase) {
            case LANDING -> tickLanding();
            case SUPPLYING -> tickSupplying();
            case REPAIRING -> tickRepairing();
            default -> {
            }
        }
    }

    private void tickLanding() {
        if (isGrounded()) {
            // 连续 5 tick 都在地面上，才算稳定落地
            if (++groundTicks < 5) return;

            try {
                BaritoneWalk.endEmergencyLand(landingBackup);
            } catch (Throwable ignored) {
            }

            landingBackup = null;

            afterLanded();
            return;
        }

        groundTicks = 0;

        // 30 秒还没落地 → 放弃本次处理，恢复追踪
        if (resupplyTimer > 20 * 30) {
            warning("降落超时，取消本次处理，恢复追踪。");

            try {
                BaritoneWalk.endEmergencyLand(landingBackup);
            } catch (Throwable ignored) {
            }

            landingBackup = null;
            pendingRepair = false;
            resupplyPhase = ResupplyPhase.NONE;
            resumeTracking();
        }
    }

    private void tickSupplying() {
        String status = RstBridge.statusName();

        if (status.equals("SUPPLY")) sawSupply = true;

        boolean supplyDone = sawSupply && !status.equals("SUPPLY");
        boolean aborted = !RstBridge.isRunning();

        if (supplyDone || aborted || resupplyTimer > 20 * 120) {
            try {
                RstBridge.cancel();
            } catch (Throwable ignored) {
            }

            resupplyPhase = ResupplyPhase.NONE;

            if (pendingRepair) {
                // 补完附魔之瓶还要回去修鞘翅
                enterRepairFlow();
                return;
            }

            info("补给结束（状态 %s），恢复原追踪目标。", status);
            resumeTracking();
        }
    }

    /** 落地后：要修鞘翅就走 RST 的修复流程，否则直接补给。 */
    private void afterLanded() {
        if (pendingRepair) {
            enterRepairFlow();
            return;
        }

        info("已落地，开始补给。");
        startSupplyNow();
    }

    /** 照搬 RST RepairElytra：灭附近的火 → 附魔之瓶 < 32 先去补 → 够了就开始修。 */
    private void enterRepairFlow() {
        if (!isNetherWastes()) {
            warning("已不在下界荒地，跳过鞘翅修复。");
            pendingRepair = false;
            resupplyPhase = ResupplyPhase.NONE;
            resumeTracking();
            return;
        }

        extinguishNearbyFire();

        if (rstXpCount() < 32) {
            info("准备获取附魔之瓶补给");
            startSupplyNow();
            return;
        }

        startRepairing();
    }

    /** 照搬 RST：把附魔之瓶换到快捷栏，低头用瓶子修鞘翅。 */
    private void startRepairing() {
        int slot = findHotbarSlotWithXp();

        if (slot < 0) {
            int invSlot = findInventorySlotWithXp();

            if (invSlot < 0) {
                warning("没有附魔之瓶，跳过鞘翅修复。");
                finishRepair();
                return;
            }

            int target = findHotbarFireworkSlot();
            if (target < 0) target = 0;

            try {
                mc.interactionManager.clickSlot(mc.player.playerScreenHandler.syncId, invSlot, target,
                        SlotActionType.SWAP, mc.player);
            } catch (Throwable ignored) {
            }

            slot = target;
        }

        repairSlot = slot;
        repairTries = 0;
        repairDelay = 0;
        resupplyPhase = ResupplyPhase.REPAIRING;

        mc.player.getInventory().setSelectedSlot(repairSlot);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(repairSlot));
        mc.player.setPitch(90.0f);

        info("开始修复");
    }

    private void tickRepairing() {
        ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);

        if (!chest.isOf(Items.ELYTRA)) {
            warning("未穿戴鞘翅!");
            finishRepair();
            return;
        }

        if (chest.getDamage() < 25) {
            info("修复完毕");
            finishRepair();
            return;
        }

        if (repairTries >= 39) {
            warning("修补鞘翅异常");
            finishRepair();
            return;
        }

        if (--repairDelay > 0) return;

        repairDelay = 4;
        repairTries++;

        mc.player.getInventory().setSelectedSlot(repairSlot);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(repairSlot));
        mc.player.setPitch(90.0f);

        try {
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
        } catch (Throwable ignored) {
        }
    }

    private void finishRepair() {
        boolean stillLow = false;

        try {
            ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);

            stillLow = chest.isOf(Items.ELYTRA)
                    && chest.getMaxDamage() > 0
                    && chest.getDamage() > chest.getMaxDamage() - 8;
        } catch (Throwable ignored) {
        }

        if (stillLow) warning("鞘翅耐久过低！");

        resupplyPhase = ResupplyPhase.NONE;
        pendingRepair = false;
        repairTries = 0;
        repairSlot = -1;

        resumeTracking();
    }

    /** RST SupplyTask.extinguishFire：把周围 3 格内的火打掉。 */
    private void extinguishNearbyFire() {
        try {
            BlockPos origin = mc.player.getBlockPos();

            for (int dx = -3; dx <= 3; dx++) {
                for (int dy = -3; dy <= 3; dy++) {
                    for (int dz = -3; dz <= 3; dz++) {
                        BlockPos pos = origin.add(dx, dy, dz);

                        if (mc.world.getBlockState(pos).isOf(net.minecraft.block.Blocks.FIRE)) {
                            mc.interactionManager.attackBlock(pos, Direction.UP);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private int findHotbarSlotWithXp() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.EXPERIENCE_BOTTLE)) return i;
        }
        return -1;
    }

    private int findInventorySlotWithXp() {
        for (int i = 9; i < 36; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.EXPERIENCE_BOTTLE)) return i;
        }
        return -1;
    }

    private int findHotbarFireworkSlot() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) return i;
        }
        return -1;
    }

    private int wornElytraRemaining() {
        if (mc.player == null) return 0;

        ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);

        return chest.isOf(Items.ELYTRA) ? chest.getMaxDamage() - chest.getDamage() : 0;
    }

    /** 玩家是否已经安全站在地面（或水里）。 */
    private boolean isGrounded() {
        if (mc.player == null) return false;

        return mc.player.isOnGround() || mc.player.isTouchingWater();
    }

    private void resumeTracking() {
        if (lastGoal == null) return;

        try {
            ElytraNavigator.setDestination(lastGoal);
            info("继续追踪：%s", lastGoal.toShortString());
        } catch (Throwable ignored) {
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (!render.get() || result == null || mc.player == null) return;

        double px = mc.player.getX();
        double pz = mc.player.getZ();

        double d = result.signedDistance(px, pz);
        double cx = px - result.a() * d;
        double cz = pz - result.b() * d;

        double dx = result.b();
        double dz = -result.a();
        double y = mc.player.getY();

        event.renderer.line(
                cx - dx * 1024.0, y, cz - dz * 1024.0,
                cx + dx * 1024.0, y, cz + dz * 1024.0,
                renderColor.get()
        );
    }

    private BlockPos tickGoal(BlockPos lastGoal, ChunkPos chunkPos) {
        Vec3d playerPos = playerPos();

        if (lastDirection == null && lastGoal != null) {
            lastDirection = lastGoal.toCenterPos().subtract(playerPos).withAxis(Direction.Axis.Y, 0.0);
        }

        RegistryKey<World> dimension = mc.world.getRegistryKey();
        int range = chunkRange.get();

        LongSet lavaChunks = collect(XaeroPlusSource.lavaColumns(dimension), chunkPos, range, true);
        LongSet newChunks = collect(XaeroPlusSource.newChunks(dimension), chunkPos, range, false);
        if (useInverseNewChunks.get()) {
            lavaChunks.addAll(collect(XaeroPlusSource.inverseNewChunks(dimension), chunkPos, range, false));
        }

        lavaChunks.removeAll(newChunks);

        lavaCount = lavaChunks.size();
        newCount = newChunks.size();

        double ratio = newChunkRatio.get();

        if (result != null) {
            double signedDistance = result.signedDistance(playerPos.x, playerPos.z);
            if (lastSignedDistance != null) {
                if (signedDistance > 0.0) return lastGoal;
                lastSignedDistance = null;
            }
        }

        if (!newChunks.isEmpty() && !lavaChunks.isEmpty()
                && !((double) newChunks.size() < ratio * (double) (lavaChunks.size() + newChunks.size()))) {

            List<double[]> red = toPoints(newChunks);
            List<double[]> blue = toPoints(lavaChunks);

            FitResult best = LineFitter.best(red, blue, playerPos.x, playerPos.z);
            result = best;
            if (best == null) return lastGoal;

            double signedDistance = best.signedDistance(playerPos.x, playerPos.z);

            Vec3d currentDirection;
            if (lastDirection != null) {
                currentDirection = lastDirection;
            } else if (lastGoal != null) {
                Vec3d delta = lastGoal.toCenterPos().subtract(playerPos);
                delta = new Vec3d(delta.x, 0.0, delta.z);
                currentDirection = delta.lengthSquared() > 1.0E-9 ? delta.normalize() : dirFromYaw(mc.player.getYaw());
            } else {
                currentDirection = dirFromYaw(mc.player.getYaw());
            }

            Vec3d tangent = chooseTangent(best, currentDirection);
            lastDirection = tangent;

            if (signedDistance > 80.0) {
                lastSignedDistance = signedDistance;
                Vec3d projected = projectToLine(best, playerPos);
                Vec3d target = projected.multiply(2.0).subtract(playerPos).add(tangent.multiply(goalDistance()));
                return BlockPos.ofFloored(target.x, target.y, target.z);
            }

            Vec3d target = playerPos.add(tangent.multiply(goalDistance()));
            return BlockPos.ofFloored(target.x, target.y, target.z);
        }

        if (lavaChunks.isEmpty()) return null;

        if (lastGoal != null) {
            if (lastDirection != null) {
                Vec3d target = playerPos.add(lastDirection.multiply(goalDistance()));
                return BlockPos.ofFloored(target.x, target.y, target.z);
            }

            if (lastGoal.toCenterPos().subtract(playerPos).lengthSquared() > sq(minDistance())) {
                return lastGoal;
            }

            Vec3d direction = lastGoal.toCenterPos().subtract(playerPos)
                    .withAxis(Direction.Axis.Y, 0.0)
                    .normalize();
            Vec3d target = playerPos.add(direction.multiply(goalDistance()));
            return BlockPos.ofFloored(target.x, target.y, target.z);
        }

        lastDirection = dirFromYaw(mc.player.getYaw());
        Vec3d target = playerPos.add(lastDirection.multiply(goalDistance()));
        return BlockPos.ofFloored(target.x, target.y, target.z);
    }

    private LongSet collect(Long2LongMap map, ChunkPos center, int range, boolean lavaFilter) {
        LongSet out = new LongOpenHashSet();
        if (map == null) return out;

        for (int x = -range; x <= range; x++) {
            for (int z = -range; z <= range; z++) {
                long key = ChunkPos.toLong(center.x + x, center.z + z);
                if (lavaFilter ? map.get(key) > 5L : map.containsKey(key)) out.add(key);
            }
        }

        return out;
    }

    private static List<double[]> toPoints(LongSet chunks) {
        List<double[]> out = new ArrayList<>(chunks.size());
        for (long key : chunks) {
            double x = 16.0 * ChunkPos.getPackedX(key) + 8.0;
            double z = 16.0 * ChunkPos.getPackedZ(key) + 8.0;
            out.add(new double[]{x, z});
        }
        return out;
    }

    private static Vec3d chooseTangent(FitResult line, Vec3d currentDirection) {
        Vec3d d1 = new Vec3d(line.b(), 0.0, -line.a()).normalize();
        Vec3d d2 = d1.multiply(-1.0);

        if (currentDirection.lengthSquared() < 1.0E-9) return d1;

        return d1.dotProduct(currentDirection.normalize()) >= 0.0 ? d1 : d2;
    }

    private static Vec3d projectToLine(FitResult line, Vec3d playerPos) {
        double d = line.signedDistance(playerPos.x, playerPos.z);
        return new Vec3d(playerPos.x - line.a() * d, playerPos.y, playerPos.z - line.b() * d);
    }

    private double goalDistance() {
        return Math.min(400, rescheduleRange.get() * 64);
    }

    private double minDistance() {
        return Math.max(100, rescheduleRange.get() * 16);
    }

    private static double sq(double value) {
        return value * value;
    }

    private static long chunkDist2(ChunkPos a, ChunkPos b) {
        long dx = a.x - b.x;
        long dz = a.z - b.z;
        return dx * dx + dz * dz;
    }

    private static Vec3d dirFromYaw(float yaw) {
        double radians = Math.toRadians(yaw);
        return new Vec3d(-Math.sin(radians), 0.0, Math.cos(radians));
    }

    private Vec3d playerPos() {
        return new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());
    }

    private boolean wearingElytra() {
        if (mc.player == null) return false;
        return mc.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA);
    }

    @Override
    public String getInfoString() {
        if (!isActive()) return null;
        return "熔岩" + lavaCount + " 新" + newCount;
    }

    private void resetGoal() {
        result = null;
        lastDirection = null;
        lastSignedDistance = null;
    }

    private void resetAll() {
        resetGoal();
        lastGoal = null;
        lastChunk = null;
    }
}
