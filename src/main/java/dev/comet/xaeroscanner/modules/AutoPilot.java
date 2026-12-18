package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.utils.BaritoneWalk;
import dev.comet.xaeroscanner.utils.RstBridge;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;

import java.util.ArrayList;
import java.util.List;

/**
 * 无人驾驶：全自动鞘翅飞行。
 *
 * 直接驱动 Rust Elytra Client（RST）的完整任务：
 *   起飞 / 巡航 / 补给 / 鞘翅修复 / 安全降落 / 火球拦截 / 自动登出
 * —— 跑的就是 RST 自己的 ModTask + ElytraTask + SupplyTask，功能与 RST 完全一致。
 *
 * 需要安装 Rust Elytra Client 模组（mod id: rust-elytra-client）。
 */
public class AutoPilot extends Module {

    public enum FlyMode {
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

    /** RST 的补给食物列表（顺序与 RustElytraClient.FoodList 一致）。 */
    public enum SupplyFood {
        金胡萝卜,
        金苹果,
        附魔金苹果,
        牛排,
        熟猪排,
        熟鸡肉;

        public int index() {
            return ordinal();
        }
    }

    private final SettingGroup sgRoute = settings.createGroup("航线");
    private final SettingGroup sgSafety = settings.createGroup("安全");
    private final SettingGroup sgDisplay = settings.createGroup("显示");
    private final SettingGroup sgHud = settings.createGroup("HUD");
    private final SettingGroup sgBaritone = settings.createGroup("Baritone");

    private final Setting<String> destX = sgRoute.add(new StringSetting.Builder()
            .name("目的地X")
            .description("输入目标坐标 X（整数，支持负数）。")
            .defaultValue("0")
            .build());

    private final Setting<String> destZ = sgRoute.add(new StringSetting.Builder()
            .name("目的地Z")
            .description("输入目标坐标 Z（整数，支持负数）。")
            .defaultValue("0")
            .build());

    private final Setting<FlyMode> mode = sgRoute.add(new EnumSetting.Builder<FlyMode>()
            .name("飞行模式")
            .description("鞘翅模式：换备用鞘翅；XP 模式：用附魔之瓶修；无尽鞘翅：自动重装不耗耐久。")
            .defaultValue(FlyMode.鞘翅模式)
            .build());

    private final Setting<Boolean> autoLog = sgSafety.add(new BoolSetting.Builder()
            .name("自动登出")
            .description("任务失败时自动退出服务器（RST 的 isAutoLog）。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> autoLogOnSeg1 = sgSafety.add(new BoolSetting.Builder()
            .name("第一段自动登出")
            .description("第一段路程失败时也自动登出（RST 的 isAutoLogOnSeg1）。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> inspectArmor = sgSafety.add(new BoolSetting.Builder()
            .name("检查盔甲")
            .description("补给前检查盔甲（RST 的 inspectArmor）。")
            .defaultValue(true)
            .build());

    private final Setting<SupplyFood> supplyFood = sgSafety.add(new EnumSetting.Builder<SupplyFood>()
            .name("补给食物")
            .description("RST 补给/回血时使用的食物（对应 RST 界面里的 Mod食物，默认金胡萝卜）。")
            .defaultValue(SupplyFood.金胡萝卜)
            .build());

    private final Setting<Boolean> displayDebug = sgDisplay.add(new BoolSetting.Builder()
            .name("调试信息")
            .description("RST 的 DisplayDebug。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> verboseDebug = sgDisplay.add(new BoolSetting.Builder()
            .name("详细调试信息")
            .description("RST 的 verboseDisplayDebug，会刷屏。")
            .defaultValue(false)
            .build());

    private boolean startedByUs;
    private double[] baritoneBackup;

    /** 检测到残留 RST 任务时，取消后延迟重试启动。 */
    private boolean pendingStart;
    private int pendingTicks;
    private int pendingX;
    private int pendingZ;
    private String lastStatus = "";
    private int statusTimer;
    /** 修补鞘翅时是否已经提示过“主手被切走”。 */
    private boolean repairSlotGuardHit;

    public AutoPilot() {
        super(XaeroScannerAddon.CATEGORY, "无人驾驶", "全自动鞘翅飞行：起飞/巡航/补给/修复/降落全套（驱动 Rust Elytra Client）。");
    }

    @Override
    public void onActivate() {
        startedByUs = false;
        lastStatus = "";
        statusTimer = 0;

        if (!RstBridge.available()) {
            warning("未检测到 Rust Elytra Client 模组（rust-elytra-client），无法无人驾驶。");
            toggle();
            return;
        }

        applySettings();

        // 备份并接管 Baritone 的烟花设置（RST 每段飞行都会把速率重置成 0.5）
        try {
            if (BaritoneWalk.available()) {
                baritoneBackup = BaritoneWalk.snapshotElytraFireworkSettings();
                applyBaritoneFireworks();
            }
        } catch (Throwable ignored) {
        }

        int targetX;
        int targetZ;

        try {
            targetX = Integer.parseInt(destX.get().trim());
            targetZ = Integer.parseInt(destZ.get().trim());
        } catch (NumberFormatException e) {
            warning("目的地坐标格式错误，请输入整数（例如 -9321）。");
            toggle();
            return;
        }

        if (RstBridge.isRunning()) {
            // 退服重进后 RST 可能残留任务状态，先取消并等待它归零，再自动重试
            info("检测到残留的 RST 任务（状态 %s），正在取消后重试…", RstBridge.statusName());

            RstBridge.cancel();

            pendingStart = true;
            pendingTicks = 0;
            pendingX = targetX;
            pendingZ = targetZ;
            return;
        }

        startTaskNow(targetX, targetZ);
    }

    @Override
    public void onDeactivate() {
        // 还原 Baritone 的烟花设置
        try {
            if (baritoneBackup != null && BaritoneWalk.available()) {
                BaritoneWalk.restoreElytraFireworkSettings(baritoneBackup);
            }
        } catch (Throwable ignored) {
        }

        baritoneBackup = null;
        pendingStart = false;

        if (!RstBridge.available()) return;

        if (startedByUs && RstBridge.isRunning()) {
            RstBridge.cancel();
            info("无人驾驶已取消。");
        }

        startedByUs = false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        // 等待残留任务结束后重试启动
        if (pendingStart) {
            pendingTicks++;

            if (!RstBridge.isRunning()) {
                pendingStart = false;
                startTaskNow(pendingX, pendingZ);
                return;
            }

            if (pendingTicks == 40) {
                // 40 tick 还在，说明状态卡死，强制重置
                info("RST 状态未归零，强制重置后启动。");
                RstBridge.forceIdle();
            } else if (pendingTicks > 45) {
                pendingStart = false;
                startTaskNow(pendingX, pendingZ);
                return;
            }

            return;
        }

        if (!startedByUs) return;

        guardRepairSlot();

        if (++statusTimer < 20) return;
        statusTimer = 0;

        String status = RstBridge.statusName();

        if (!status.equals(lastStatus)) {
            lastStatus = status;

            if (!status.equals("?") && !status.equals("NO_TASK")) {
                info("状态：%s", status);
            }

            // RST 每段飞行开始都会把 elytraFireworkSpeed 重置为 0.5，这里再覆盖回来
            if (status.equals("FLYING")) applyBaritoneFireworks();
        }

        // 任务结束（完成或失败）→ 自动关闭模块
        if (!RstBridge.isRunning()) {
            info("任务已结束，无人驾驶关闭。");
            startedByUs = false;
            toggle();
        }
    }

    private void startTaskNow(int targetX, int targetZ) {
        try {
            RstBridge.startTask(mode.get().taskType(), autoLog.get(), autoLogOnSeg1.get(),
                    targetX, targetZ);

            startedByUs = true;
            lastStatus = "";
            statusTimer = 0;
            info("无人驾驶启动：模式 %s，目的地 (%d, %d)", mode.get(), targetX, targetZ);
        } catch (Throwable e) {
            warning("启动 RST 任务失败：" + e.getClass().getSimpleName());
            toggle();
        }
    }
    /**
     * RST 的鞘翅修复循环只在开始时选一次附魔之瓶，之后每 4 tick 使用一次主手物品。
     * 如果修复途中主手被切到武器（例如拦截火球时攻击类模块切刀），RST 不会自己切回来，
     * 修复会连续失败 40 次并抛出「修补鞘翅异常」触发自动登出。
     * 这里在 REPAIR_ELYTRA 期间把主手强制切回附魔之瓶，并把切换同步给服务端。
     */
    private void guardRepairSlot() {
        if (mc.player == null) return;

        if (!"REPAIR_ELYTRA".equals(RstBridge.statusName())) {
            repairSlotGuardHit = false;
            return;
        }

        if (mc.player.getMainHandStack().isOf(Items.EXPERIENCE_BOTTLE)) return;

        for (int i = 0; i < 9; i++) {
            if (!mc.player.getInventory().getStack(i).isOf(Items.EXPERIENCE_BOTTLE)) continue;

            mc.player.getInventory().setSelectedSlot(i);
            mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(i));

            if (!repairSlotGuardHit) {
                repairSlotGuardHit = true;
                info("修补鞘翅时主手被切走，已自动切回附魔之瓶。");
            }

            return;
        }
    }

    private final Setting<Boolean> overrideFireworkSpeed = sgBaritone.add(new BoolSetting.Builder()
            .name("覆盖烟花速率")
            .description("RST 每次开飞都会把 Baritone 的 elytraFireworkSpeed 强制设成 0.5；开启后由这里接管。")
            .defaultValue(false)
            .build());

    private final Setting<Double> fireworkSpeed = sgBaritone.add(new DoubleSetting.Builder()
            .name("烟花速率")
            .description("对应 Baritone 的 elytraFireworkSpeed（数值越大越费烟花）。")
            .defaultValue(0.5)
            .range(0.1, 2.0)
            .sliderRange(0.1, 1.5)
            .visible(overrideFireworkSpeed::get)
            .build());

    private final Setting<Boolean> conserveFireworks = sgBaritone.add(new BoolSetting.Builder()
            .name("节省烟花")
            .description("对应 Baritone 的 elytraConserveFireworks：只在必要时放烟花。")
            .defaultValue(false)
            .build());
    private final Setting<Boolean> showHud = sgHud.add(new BoolSetting.Builder()
            .name("显示HUD")
            .description("在屏幕上显示无人驾驶的飞行信息。")
            .defaultValue(true)
            .build());

    private final Setting<Integer> hudX = sgHud.add(new IntSetting.Builder()
            .name("HUD X坐标")
            .defaultValue(5)
            .range(0, 5000)
            .sliderRange(0, 1920)
            .visible(showHud::get)
            .build());

    private final Setting<Integer> hudY = sgHud.add(new IntSetting.Builder()
            .name("HUD Y坐标")
            .defaultValue(5)
            .range(0, 5000)
            .sliderRange(0, 1080)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudMode = sgHud.add(new BoolSetting.Builder()
            .name("显示模式")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudStatus = sgHud.add(new BoolSetting.Builder()
            .name("显示状态")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudRemain = sgHud.add(new BoolSetting.Builder()
            .name("显示剩余距离")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudFlown = sgHud.add(new BoolSetting.Builder()
            .name("显示已飞距离")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudSpeed = sgHud.add(new BoolSetting.Builder()
            .name("显示平均速度")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudEta = sgHud.add(new BoolSetting.Builder()
            .name("显示剩余时间")
            .defaultValue(true)
            .visible(showHud::get)
            .build());

    private final Setting<Boolean> hudShadow = sgHud.add(new BoolSetting.Builder()
            .name("文字阴影")
            .defaultValue(true)
            .visible(showHud::get)
            .build());
    /** 把模块里的烟花设置写进 Baritone（RST 会覆盖，所以每次开飞都要重设）。 */
    private void applyBaritoneFireworks() {
        try {
            if (!BaritoneWalk.available()) return;

            if (overrideFireworkSpeed.get()) {
                BaritoneWalk.setElytraFireworkSpeed(fireworkSpeed.get());
            }

            BaritoneWalk.setElytraConserveFireworks(conserveFireworks.get());
        } catch (Throwable ignored) {
        }
    }
    private void applySettings() {
        RstBridge.setBool("isAutoLog", autoLog.get());
        RstBridge.setBool("isAutoLogOnSeg1", autoLogOnSeg1.get());
        RstBridge.setBool("inspectArmor", inspectArmor.get());
        RstBridge.setBool("DisplayDebug", displayDebug.get());
        RstBridge.setBool("verboseDisplayDebug", verboseDebug.get());

        // 补给食物（RST 的 Mod食物 / FoodList[FoodIndex]）
        RstBridge.setInt("FoodIndex", supplyFood.get().index());

        // 关掉 RST 自带的 HUD，改由本模块自己画
        RstBridge.setBool("enableHud", false);
    }

    // ---------------------------------------------------------------- HUD

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!showHud.get()) return;
        if (mc.player == null || mc.world == null) return;
        if (!RstBridge.available() || !RstBridge.isRunning()) return;

        List<String> lines = new ArrayList<>();

        if (hudMode.get()) lines.add("模式: " + mode.get());
        if (hudStatus.get()) lines.add("[无人驾驶] " + translateStatus(RstBridge.statusName()));
        if (hudRemain.get()) lines.add(String.format("剩余距离: %.0f 格", RstBridge.number("TaskRemainDistance")));
        if (hudFlown.get()) lines.add(String.format("已飞距离: %.0f 格", RstBridge.number("TaskFlyDistance")));
        if (hudSpeed.get()) lines.add(String.format("平均速度: %.1f 格/秒", RstBridge.number("TaskAverageSpeed")));
        if (hudEta.get()) lines.add("预计剩余: " + formatEta(RstBridge.number("TaskRemainSecond")));

        int drawX = hudX.get();
        int drawY = hudY.get();

        for (String line : lines) {
            event.drawContext.drawText(mc.textRenderer, line, drawX, drawY, 0xFFFFFFFF, hudShadow.get());
            drawY += mc.textRenderer.fontHeight + 2;
        }
    }

    private String translateStatus(String status) {
        return switch (status) {
            case "NO_TASK" -> "空闲";
            case "START" -> "启动中";
            case "SUPPLY" -> "补给中";
            case "FLYING" -> "飞行中";
            case "LANDING" -> "降落中";
            case "REPAIR_ELYTRA" -> "修复鞘翅";
            default -> status;
        };
    }

    private String formatEta(double seconds) {
        if (Double.isNaN(seconds) || seconds <= 0) return "--:--:--";

        long total = (long) seconds;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;

        return String.format("%02d:%02d:%02d", h, m, s);
    }
}
