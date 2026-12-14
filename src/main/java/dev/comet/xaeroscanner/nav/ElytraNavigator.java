package dev.comet.xaeroscanner.nav;

import net.minecraft.util.math.BlockPos;

import java.lang.reflect.Method;

/**
 * 通过反射驱动 Baritone 的鞘翅进程，避免编译期硬依赖 baritone-meteor。
 * 对应 baritone.api.BaritoneAPI#getProvider() -> IBaritoneProvider#getPrimaryBaritone()
 *      -> IBaritone#getElytraProcess() -> IElytraProcess#pathTo(BlockPos) / #currentDestination() / #onLostControl()
 */
public final class ElytraNavigator {

    private static boolean initialized;
    private static boolean available;

    private static Object elytraProcess;
    private static Method pathTo;
    private static Method currentDestination;
    private static Method onLostControl;

    private ElytraNavigator() {
    }

    public static synchronized boolean isAvailable() {
        ensureInit();
        return available;
    }

    private static synchronized void ensureInit() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> api = Class.forName("baritone.api.BaritoneAPI");
            Object provider = api.getMethod("getProvider").invoke(null);

            Class<?> providerItf = Class.forName("baritone.api.IBaritoneProvider");
            Object primary = providerItf.getMethod("getPrimaryBaritone").invoke(provider);

            Class<?> baritoneItf = Class.forName("baritone.api.IBaritone");
            elytraProcess = baritoneItf.getMethod("getElytraProcess").invoke(primary);

            Class<?> elytraItf = Class.forName("baritone.api.process.IElytraProcess");
            Class<?> goalClass = Class.forName("baritone.api.pathing.goals.Goal");

            for (Method m : elytraItf.getMethods()) {
                String name = m.getName();
                if (name.equals("pathTo") && m.getParameterCount() == 1
                        && !goalClass.isAssignableFrom(m.getParameterTypes()[0])) {
                    // 只认 pathTo(BlockPos)，避开 pathTo(Goal) 重载
                    pathTo = m;
                } else if (name.equals("currentDestination") && m.getParameterCount() == 0) {
                    currentDestination = m;
                } else if (name.equals("onLostControl") && m.getParameterCount() == 0) {
                    onLostControl = m;
                }
            }

            available = elytraProcess != null && pathTo != null && currentDestination != null;
        } catch (Throwable ignored) {
            available = false;
        }
    }

    public static BlockPos currentDestination() {
        if (!available) return null;
        try {
            return (BlockPos) currentDestination.invoke(elytraProcess);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void setDestination(BlockPos pos) {
        if (!available || pos == null) return;
        try {
            pathTo.invoke(elytraProcess, pos);
        } catch (Throwable ignored) {
        }
    }

    public static void cancel() {
        if (!available || onLostControl == null || elytraProcess == null) return;
        try {
            onLostControl.invoke(elytraProcess);
        } catch (Throwable ignored) {
        }
    }
}
