package dev.comet.xaeroscanner.utils;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import net.minecraft.util.math.BlockPos;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Baritone 的薄封装：只用来"自动向前走"。
 *
 * 注意：没装 Baritone 时，加载这个类会抛 NoClassDefFoundError，
 * 所以调用方必须用 try/catch(Throwable) 包住，先调用 {@link #available()} 判断。
 */
public final class BaritoneWalk {

    private BaritoneWalk() {
    }

    public static boolean available() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader.isModLoaded("baritone-meteor")
                    || loader.isModLoaded("baritone")
                    || loader.isModLoaded("baritone-api");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 让 Baritone 走向指定 XZ。 */
    public static void walkTo(int x, int z) {
        IBaritone baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        baritone.getCustomGoalProcess().setGoalAndPath(new GoalXZ(x, z));
    }

    /** 让 Baritone 走向某个方块（GoalBlock 会尽量停在方块上）。 */
    public static void walkToBlock(int x, int y, int z) {
        IBaritone baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        baritone.getCustomGoalProcess().setGoalAndPath(new GoalBlock(x, y, z));
    }

    /** 取当前寻路目标（用于暂停后恢复）。 */
    public static Object getGoal() {
        return BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess().getGoal();
    }

    /** 用之前保存的目标恢复寻路。 */
    public static void resumeWith(Object goal) {
        if (!(goal instanceof Goal target)) return;

        BaritoneAPI.getProvider().getPrimaryBaritone().getCustomGoalProcess().setGoalAndPath(target);
    }
    /** 打开 Baritone 的紧急降落，并把"降落前最少烟花数"调高，逼迫它现在找地方降落。 */
    public static Object[] beginEmergencyLand(int minFireworks) {
        Settings settings = BaritoneAPI.getSettings();
        Object[] previous = {
                settings.elytraAllowEmergencyLand.value,
                settings.elytraMinFireworksBeforeLanding.value
        };

        settings.elytraAllowEmergencyLand.value = true;
        settings.elytraMinFireworksBeforeLanding.value = Math.max(1, minFireworks);

        return previous;
    }

    public static void endEmergencyLand(Object[] previous) {
        if (previous == null || previous.length < 2) return;

        Settings settings = BaritoneAPI.getSettings();

        if (previous[0] instanceof Boolean allow) settings.elytraAllowEmergencyLand.value = allow;
        if (previous[1] instanceof Integer min) settings.elytraMinFireworksBeforeLanding.value = min;
    }


    /** 鞘翅进程是否正在运行。 */
    public static boolean isElytraActive() {
        return BaritoneAPI.getProvider().getPrimaryBaritone().getElytraProcess().isActive();
    }
    /** Baritone 自己判断此刻取消鞘翅进程是否安全（它内部有降落/寻路状态机）。 */
    public static boolean isElytraSafeToCancel() {
        try {
            return BaritoneAPI.getProvider().getPrimaryBaritone().getElytraProcess().isSafeToCancel();
        } catch (Throwable ignored) {
            return true;
        }
    }
    /** 读/写 Baritone 的烟花相关设置：返回旧值数组，便于恢复。 */
    public static double[] snapshotElytraFireworkSettings() {
        Settings settings = BaritoneAPI.getSettings();

        return new double[]{
                settings.elytraFireworkSpeed.value,
                settings.elytraAutoJump.value ? 1.0 : 0.0,
                settings.elytraConserveFireworks.value ? 1.0 : 0.0
        };
    }

    public static void restoreElytraFireworkSettings(double[] previous) {
        if (previous == null || previous.length < 3) return;

        Settings settings = BaritoneAPI.getSettings();
        settings.elytraFireworkSpeed.value = previous[0];
        settings.elytraAutoJump.value = previous[1] > 0.5;
        settings.elytraConserveFireworks.value = previous[2] > 0.5;
    }

    /** 覆盖 Baritone 的烟花速率（RST 会把它强制设成 0.5，这里再改回你想要的）。 */
    public static void setElytraFireworkSpeed(double speed) {
        BaritoneAPI.getSettings().elytraFireworkSpeed.value = speed;
    }

    public static void setElytraConserveFireworks(boolean conserve) {
        BaritoneAPI.getSettings().elytraConserveFireworks.value = conserve;
    }
    /** 当前是否还在寻路。 */
    public static boolean isPathing() {
        return BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().isPathing();
    }

    /** 停止一切寻路动作。 */
    public static void stop() {
        BaritoneAPI.getProvider().getPrimaryBaritone().getPathingBehavior().cancelEverything();
    }

    /** 关掉 Baritone 的自动挖掘/放置，避免它把我们维护的高速挖坏。 */
    public static boolean[] disableBreakAndPlace() {
        Settings settings = BaritoneAPI.getSettings();
        boolean[] previous = {settings.allowBreak.value, settings.allowPlace.value};

        settings.allowBreak.value = false;
        settings.allowPlace.value = false;

        return previous;
    }

    public static void restore(boolean[] previous) {
        if (previous == null || previous.length < 2) return;

        Settings settings = BaritoneAPI.getSettings();
        settings.allowBreak.value = previous[0];
        settings.allowPlace.value = previous[1];
    }
}
