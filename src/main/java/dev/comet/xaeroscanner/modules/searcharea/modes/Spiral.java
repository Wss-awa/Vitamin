package dev.comet.xaeroscanner.modules.searcharea.modes;

import dev.comet.xaeroscanner.modules.searcharea.SearchArea;
import dev.comet.xaeroscanner.modules.searcharea.SearchAreaMode;
import dev.comet.xaeroscanner.modules.searcharea.SearchAreaModes;
import dev.comet.xaeroscanner.utils.Utils;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.util.math.BlockPos;

import java.util.Properties;

/**
 * 螺旋搜索：从当前位置开始，按固定间隔不断向外螺旋。
 * 移植自 jefff-mod 的 com.stash.hunt.modules.searcharea.modes.Spiral。
 */
public class Spiral extends SearchAreaMode {

    private BlockPos initialPos;
    private BlockPos currPos;
    private float yawDirection = -90.0F;
    private boolean mainPath = true;
    private int spiralWidth;
    private int spiralHeight;

    private boolean goingToStart = true;
    private long startTime;

    public Spiral(SearchArea searchArea) {
        super(searchArea, SearchAreaModes.Spiral);
    }

    @Override
    public void onActivate() {
        // 启动时 Meteor 会从配置里恢复「启用状态」，那时还没有玩家
        if (mc.player == null) return;

        startTime = System.nanoTime();
        goingToStart = true;

        Properties saved = load();

        if (saved != null) {
            BlockPos fallback = mc.player.getBlockPos();
            initialPos = posFromString(saved.getProperty("initialPos"), fallback);
            currPos = posFromString(saved.getProperty("currPos"), fallback);
            yawDirection = Float.parseFloat(saved.getProperty("yawDirection", "-90"));
            mainPath = Boolean.parseBoolean(saved.getProperty("mainPath", "true"));
            spiralWidth = Integer.parseInt(saved.getProperty("spiralWidth", "0"));
            spiralHeight = Integer.parseInt(saved.getProperty("spiralHeight", "0"));

            ChatUtils.info("已读取上次保存的路径，前往上次的位置。");
        } else {
            initialPos = mc.player.getBlockPos();
            currPos = initialPos;
            yawDirection = -90.0F;
            mainPath = true;
            spiralWidth = 0;
            spiralHeight = 0;
        }
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();
        saveState();
    }

    private void saveState() {
        if (initialPos == null || currPos == null) return;

        Properties props = new Properties();
        props.setProperty("initialPos", posToString(initialPos));
        props.setProperty("currPos", posToString(currPos));
        props.setProperty("yawDirection", Float.toString(yawDirection));
        props.setProperty("mainPath", Boolean.toString(mainPath));
        props.setProperty("spiralWidth", Integer.toString(spiralWidth));
        props.setProperty("spiralHeight", Integer.toString(spiralHeight));
        save(props);
    }

    @Override
    public void onTick() {
        if (mc.player == null) return;

        // 切换模式时新实例可能还没 onActivate，先补一次初始化
        if (initialPos == null || currPos == null) {
            onActivate();
            if (initialPos == null || currPos == null) return;
        }

        if ((double) (System.nanoTime() - startTime) > 6.0E11) {
            startTime = System.nanoTime();
            saveState();
        }

        if (System.nanoTime() < paused) {
            Utils.setPressed(mc.options.forwardKey, false);
            return;
        }

        int blockGap = 16 * searchArea.rowGapValue();

        if (goingToStart) {
            double distance = Math.sqrt(mc.player.getBlockPos().getSquaredDistance(
                    currPos.getX(), mc.player.getY(), currPos.getZ()));

            if (distance < 5.0) {
                goingToStart = false;
                mc.player.setVelocity(0.0, 0.0, 0.0);
            } else {
                mc.player.setYaw((float) Rotations.getYaw(currPos.toCenterPos()));
                Utils.setPressed(mc.options.forwardKey, true);
            }
        } else {
            Utils.setPressed(mc.options.forwardKey, true);
            mc.player.setYaw(yawDirection);

            if (mainPath && Math.abs(mc.player.getX() - (double) initialPos.getX()) >= (double) (blockGap + spiralWidth)) {
                yawDirection += 90.0F;
                initialPos = new BlockPos((int) mc.player.getX(), initialPos.getY(), initialPos.getZ());
                spiralWidth += blockGap;
                mainPath = false;
                mc.player.setVelocity(0.0, 0.0, 0.0);
            } else if (!mainPath && Math.abs(mc.player.getZ() - (double) initialPos.getZ()) >= (double) (blockGap + spiralHeight)) {
                yawDirection += 90.0F;
                initialPos = new BlockPos(initialPos.getX(), initialPos.getY(), (int) mc.player.getZ());
                spiralHeight += blockGap;
                mainPath = true;
                mc.player.setVelocity(0.0, 0.0, 0.0);
            }
        }
    }
}
