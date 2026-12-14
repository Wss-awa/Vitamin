package dev.comet.xaeroscanner.utils;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Rust Elytra Client (RST) 的反射桥。
 *
 * 不复制 RST 的代码，而是直接调用它自己的任务入口：
 *   ModTask.startTask(TaskType, autoLog, autoLogOnSeg1, x, z)
 *   RustElytraClient.ModStatus = canceled   （取消）
 *
 * 这样飞行的完整逻辑（起飞/巡航/补给/修复/降落/火球拦截）全部由 RST 本体执行。
 * 没装 RST 时所有方法都安全返回，不会崩。
 */
public final class RstBridge {

    private static final String CLIENT = "dev.rstminecraft.RustElytraClient";
    private static final String TASK = "dev.rstminecraft.ModTask";
    private static final String MOD_STATUS = "dev.rstminecraft.RustElytraClient$ModStatuses";
    private static final String TASK_TYPE = "dev.rstminecraft.ModTask$TaskType";

    private RstBridge() {
    }

    public static boolean available() {
        try {
            if (!FabricLoader.getInstance().isModLoaded("rust-elytra-client")) return false;

            Class.forName(CLIENT);
            Class.forName(TASK);

            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 写 RustElytraClient 里的 BoolConfigEntry。 */
    public static void setBool(String fieldName, boolean value) {
        try {
            Class<?> client = Class.forName(CLIENT);
            Field field = client.getField(fieldName);
            Object entry = field.get(null);

            if (entry == null) return;

            entry.getClass().getMethod("set", boolean.class).invoke(entry, value);
        } catch (Throwable ignored) {
        }
    }

    /** 写 RustElytraClient 里的 IntConfigEntry。 */
    public static void setInt(String fieldName, int value) {
        try {
            Class<?> client = Class.forName(CLIENT);
            Field field = client.getField(fieldName);
            Object entry = field.get(null);

            if (entry == null) return;

            entry.getClass().getMethod("set", int.class).invoke(entry, value);
        } catch (Throwable ignored) {
        }
    }

    public static boolean getBool(String fieldName) {
        try {
            Class<?> client = Class.forName(CLIENT);
            Object entry = client.getField(fieldName).get(null);

            if (entry == null) return false;

            return (boolean) entry.getClass().getMethod("get").invoke(entry);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 读 RustElytraClient 里的 IntConfigEntry（例如 FoodIndex）。 */
    public static int getInt(String fieldName, int fallback) {
        try {
            Class<?> client = Class.forName(CLIENT);
            Object entry = client.getField(fieldName).get(null);

            if (entry == null) return fallback;

            Object value = entry.getClass().getMethod("get").invoke(entry);

            return value instanceof Number number ? number.intValue() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /** 取 RST 的补给食物物品（FoodList[FoodIndex]），取不到返回 null。 */
    public static Object foodItem() {
        try {
            Class<?> client = Class.forName(CLIENT);

            Object list = client.getField("FoodList").get(null);
            if (!(list instanceof Object[] array) || array.length == 0) return null;

            int index = getInt("FoodIndex", 0);
            if (index < 0 || index >= array.length) index = 0;

            return array[index];
        } catch (Throwable ignored) {
            return null;
        }
    }
    /**
     * 启动 RST 的飞行任务。
     *
     * @param taskType "ELYTRA" / "EXP_BOTTLE" / "INFINITY_ELYTRA"
     */
    public static void startTask(String taskType, boolean autoLog, boolean autoLogOnSeg1, int x, int z) {
        try {
            Class<?> taskClass = Class.forName(TASK);
            Class<?> typeClass = Class.forName(TASK_TYPE);

            @SuppressWarnings({"unchecked", "rawtypes"})
            Object type = Enum.valueOf((Class<? extends Enum>) typeClass, taskType);

            Method method = taskClass.getMethod("startTask",
                    typeClass, boolean.class, boolean.class, int.class, int.class);

            method.invoke(null, type, autoLog, autoLogOnSeg1, x, z);
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
    }

    /** 取消当前任务（等同 RST 界面的"取消飞行"）。 */
    public static void cancel() {
        try {
            Class<?> statusClass = Class.forName(MOD_STATUS);

            @SuppressWarnings({"unchecked", "rawtypes"})
            Object canceled = Enum.valueOf((Class<? extends Enum>) statusClass, "canceled");

            Class.forName(CLIENT).getField("ModStatus").set(null, canceled);
        } catch (Throwable ignored) {
        }
    }

    /** 调用 RST ModTask 的静态数值方法（TaskRemainDistance / TaskFlyDistance / TaskAverageSpeed / TaskRemainSecond）。 */
    public static double number(String methodName) {
        try {
            net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
            if (mc.player == null) return Double.NaN;

            Class<?> task = Class.forName(TASK);

            for (Method method : task.getMethods()) {
                if (!method.getName().equals(methodName)) continue;
                if (method.getParameterCount() != 1) continue;

                Object value = method.invoke(null, mc.player);

                if (value instanceof Number number) return number.doubleValue();
            }
        } catch (Throwable ignored) {
        }

        return Double.NaN;
    }
    /** 强制把 RST 状态重置为空闲（用于退服/重进后残留的任务状态）。 */
    public static void forceIdle() {
        try {
            Class<?> taskClass = Class.forName(TASK);
            Class<?> statusClass = Class.forName("dev.rstminecraft.ModTask$TaskStatus");

            @SuppressWarnings({"unchecked", "rawtypes"})
            Object noTask = Enum.valueOf((Class<? extends Enum>) statusClass, "NO_TASK");

            taskClass.getField("status").set(null, noTask);

            Class<?> modStatusClass = Class.forName(MOD_STATUS);

            @SuppressWarnings({"unchecked", "rawtypes"})
            Object idle = Enum.valueOf((Class<? extends Enum>) modStatusClass, "idle");

            Class.forName(CLIENT).getField("ModStatus").set(null, idle);

            System.out.println("[Vitamin] 已强制重置 RST 任务状态");
        } catch (Throwable e) {
            System.out.println("[Vitamin] 重置 RST 状态失败: " + e);
        }
    }
    /** 当前任务状态名，例如 NO_TASK / FLYING / SUPPLY。 */
    public static String statusName() {
        try {
            Object status = Class.forName(TASK).getField("status").get(null);

            return status == null ? "?" : status.toString();
        } catch (Throwable ignored) {
            return "?";
        }
    }

    public static boolean isRunning() {
        String status = statusName();

        return !status.equals("?") && !status.equals("NO_TASK");
    }
}
