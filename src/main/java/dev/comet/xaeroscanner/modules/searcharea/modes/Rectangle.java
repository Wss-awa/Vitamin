package dev.comet.xaeroscanner.modules.searcharea.modes;

import dev.comet.xaeroscanner.modules.searcharea.SearchArea;
import dev.comet.xaeroscanner.modules.searcharea.SearchAreaMode;
import dev.comet.xaeroscanner.modules.searcharea.SearchAreaModes;
import dev.comet.xaeroscanner.utils.Utils;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.misc.AutoReconnect;
import meteordevelopment.meteorclient.systems.modules.movement.EntityControl;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.util.math.BlockPos;

import java.util.Properties;

/**
 * 矩形搜索：从起点走到终点，然后按固定间隔折返扫过整个矩形。
 * 移植自 jefff-mod 的 com.stash.hunt.modules.searcharea.modes.Rectangle。
 */
public class Rectangle extends SearchAreaMode {

    private BlockPos initialPos;
    private BlockPos targetPos;
    private BlockPos currPos;
    private float yawDirection = 90.0F;
    private boolean mainPath = true;
    private int lastCompleteRowZ;

    private boolean goingToStart = true;
    private long startTime;

    public Rectangle(SearchArea searchArea) {
        super(searchArea, SearchAreaModes.Rectangle);
    }

    @Override
    public void onActivate() {
        // 启动时 Meteor 会从配置里恢复「启用状态」，那时还没有玩家
        if (mc.player == null) return;

        goingToStart = true;
        startTime = System.nanoTime();

        Properties saved = load();

        if (saved != null) {
            BlockPos fallback = mc.player.getBlockPos();
            initialPos = posFromString(saved.getProperty("initialPos"), fallback);
            targetPos = posFromString(saved.getProperty("targetPos"), fallback);
            currPos = posFromString(saved.getProperty("currPos"), fallback);
            yawDirection = Float.parseFloat(saved.getProperty("yawDirection", "90"));
            mainPath = Boolean.parseBoolean(saved.getProperty("mainPath", "true"));
            lastCompleteRowZ = Integer.parseInt(saved.getProperty("lastCompleteRowZ", "0"));
        } else {
            initialPos = searchArea.startPos.get();
            targetPos = searchArea.targetPos.get();
            currPos = initialPos;
            yawDirection = 90.0F;
            mainPath = true;
            lastCompleteRowZ = (int) mc.player.getZ();
        }
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();
        saveState();
    }

    private void saveState() {
        if (initialPos == null || targetPos == null || currPos == null) return;

        Properties props = new Properties();
        props.setProperty("initialPos", posToString(initialPos));
        props.setProperty("targetPos", posToString(targetPos));
        props.setProperty("currPos", posToString(currPos));
        props.setProperty("yawDirection", Float.toString(yawDirection));
        props.setProperty("mainPath", Boolean.toString(mainPath));
        props.setProperty("lastCompleteRowZ", Integer.toString(lastCompleteRowZ));
        save(props);
    }

    private void printRectangleEstimate() {
        Module entityControl = Modules.get().get(EntityControl.class);
        if (entityControl == null) return;

        Setting<Double> speedSetting = entityControl.settings.get("horizontal-speed", Double.class);
        if (speedSetting == null) return;

        double speedBPS = speedSetting.get();
        if (speedBPS <= 0.0) return;

        double rowDistance = Math.abs(initialPos.getX() - targetPos.getX());
        int rowCount = Math.abs(currPos.getZ() - targetPos.getZ()) / 16 / searchArea.rowGapValue();
        double totalBlocks = (double) rowCount * (rowDistance + (double) (searchArea.rowGapValue() * 16));

        long totalSeconds = (long) (totalBlocks / speedBPS);
        long hours = totalSeconds / 3600L;
        long minutes = totalSeconds % 3600L / 60L;
        long seconds = totalSeconds % 60L;

        ChatUtils.info("预计需要 %02d 小时 %02d 分 %02d 秒（船飞速度 %.2f，行距 %d 区块）",
                hours, minutes, seconds, speedBPS, searchArea.rowGapValue());
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;

        // 切换模式时新实例可能还没 onActivate，先补一次初始化
        if (initialPos == null || targetPos == null || currPos == null) {
            onActivate();
            if (initialPos == null || targetPos == null || currPos == null) return;
        }

        if ((double) (System.nanoTime() - startTime) > 6.0E11) {
            startTime = System.nanoTime();
            saveState();
        }

        if (goingToStart) {
            double distance = Math.sqrt(mc.player.getBlockPos().getSquaredDistance(
                    currPos.getX(), mc.player.getY(), currPos.getZ()));

            if (distance < 5.0) {
                goingToStart = false;
                mc.player.setVelocity(0.0, 0.0, 0.0);
                printRectangleEstimate();
            } else {
                mc.player.setYaw((float) Rotations.getYaw(currPos.toCenterPos()));
                Utils.setPressed(mc.options.forwardKey, true);
            }
        } else {
            Utils.setPressed(mc.options.forwardKey, true);
            mc.player.setYaw(yawDirection);

            double distanceToTarget = Math.sqrt(mc.player.getBlockPos().getSquaredDistance(
                    targetPos.getX(), mc.player.getY(), targetPos.getZ()));

            if (distanceToTarget < 20.0) {
                Utils.setPressed(mc.options.forwardKey, false);
                searchArea.toggle();

                if (searchArea.disconnectOnCompletion.get()) {
                    AutoReconnect autoReconnect = Modules.get().get(AutoReconnect.class);
                    if (autoReconnect != null && autoReconnect.isActive()) autoReconnect.toggle();
                }

                ChatUtils.info("路径已完成。");
            } else if (mainPath && yawDirection == -90.0F
                    && mc.player.getX() >= (double) Math.max(initialPos.getX(), targetPos.getX())
                    || yawDirection == 90.0F
                    && mc.player.getX() <= (double) Math.min(initialPos.getX(), targetPos.getX())) {
                yawDirection = mc.player.getZ() < (double) targetPos.getZ() ? 0.0F : 180.0F;
                mainPath = false;
                mc.player.setVelocity(0.0, 0.0, 0.0);
            } else if (!mainPath
                    && Math.abs(mc.player.getZ() - (double) lastCompleteRowZ) >= (double) (16 * searchArea.rowGapValue())) {
                lastCompleteRowZ = (int) mc.player.getZ();
                yawDirection = (double) initialPos.getX() > mc.player.getX() ? -90.0F : 90.0F;
                mainPath = true;
                mc.player.setVelocity(0.0, 0.0, 0.0);
            }
        }
    }
}
