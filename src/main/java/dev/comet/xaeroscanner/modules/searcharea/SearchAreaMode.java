package dev.comet.xaeroscanner.modules.searcharea;

import dev.comet.xaeroscanner.utils.Utils;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

/**
 * 移植自 jefff-mod 的 com.stash.hunt.modules.searcharea.SearchAreaMode。
 * 原版用 Gson 存 Json；这里改成 java.util.Properties，避免额外依赖，行为一致。
 */
public class SearchAreaMode {

    protected final SearchArea searchArea;
    protected final MinecraftClient mc;
    private final SearchAreaModes type;

    protected long paused = 0L;

    public SearchAreaMode(SearchArea searchArea, SearchAreaModes type) {
        this.searchArea = searchArea;
        this.mc = MinecraftClient.getInstance();
        this.type = type;
    }

    public void onTick() {
    }

    public void onActivate() {
    }

    public void onDeactivate() {
        if (mc.options != null) Utils.setPressed(mc.options.forwardKey, false);
    }

    public void disable() {
        if (searchArea.isActive()) searchArea.toggle();
    }

    private File saveDirectory() {
        String name = searchArea.saveLocation.get();
        if (name == null || name.isEmpty()) return null;
        return new File(new File(MeteorClient.FOLDER, "search-area"), name);
    }

    private File getSaveFile() {
        File dir = saveDirectory();
        return dir == null ? null : new File(dir, type + ".properties");
    }

    protected void save(Properties props) {
        File file = getSaveFile();
        if (file == null) return;

        try {
            file.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(file)) {
                props.store(out, "Vitamin search area");
            }
        } catch (IOException ignored) {
        }
    }

    protected Properties load() {
        File file = getSaveFile();
        if (file == null || !file.exists()) return null;

        try (FileInputStream in = new FileInputStream(file)) {
            Properties props = new Properties();
            props.load(in);
            return props;
        } catch (IOException ignored) {
            return null;
        }
    }

    public void clear() {
        File file = getSaveFile();
        if (file != null) file.delete();
    }

    public void clearAll() {
        File dir = saveDirectory();
        if (dir == null) return;

        for (SearchAreaModes mode : SearchAreaModes.values()) {
            new File(dir, mode + ".properties").delete();
        }
    }

    @Override
    public String toString() {
        return type.toString();
    }

    protected static String posToString(BlockPos pos) {
        if (pos == null) return "";
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    protected static BlockPos posFromString(String value, BlockPos fallback) {
        if (value == null) return fallback;

        try {
            String[] parts = value.split(",");
            return new BlockPos(
                    Integer.parseInt(parts[0].trim()),
                    Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim())
            );
        } catch (Exception ignored) {
            return fallback;
        }
    }

    @SuppressWarnings("unused")
    protected static class PathingData {
        public BlockPos initialPos;
        public BlockPos currPos;
        public float yawDirection;
        public boolean mainPath;
    }
}
