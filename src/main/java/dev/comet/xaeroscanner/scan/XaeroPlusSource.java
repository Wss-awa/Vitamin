package dev.comet.xaeroscanner.scan;

import it.unimi.dsi.fastutil.longs.Long2LongMap;
import net.minecraft.registry.RegistryKey;
import net.minecraft.world.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * 通过反射读取 XaeroPlus 的三套区块高亮缓存，避免编译期硬依赖。
 * 对应 XaeroPlus:
 *   xaeroplus.module.ModuleManager#getModule(Class)
 *   xaeroplus.module.impl.LavaColumns#lavaColumnsCache
 *   xaeroplus.module.impl.LiquidNewChunks#newChunksCache / #inverseNewChunksCache
 *   xaeroplus.feature.highlights.SavableHighlightCacheInstance#get() -> ChunkHighlightCache#getCacheMap(RegistryKey)
 */
public final class XaeroPlusSource {

    private static boolean initialized;
    private static boolean available;

    private static Object lavaColumns;
    private static Object liquidNewChunks;

    private static Method cacheGet;
    private static Method getCacheMap;
    private static Method isEnabled;
    private static Method enable;
    private static Method disable;

    private static Object paletteNewChunks;
    private static Object oldChunks;
    private static Method isNewChunk;
    private static Method isOldChunk;

    /** 记录「是我们打开的」模块名，关闭模块时只还原这些，不碰你原本就开着的。 */
    private static final List<String> selfEnabled = new ArrayList<>();

    private XaeroPlusSource() {
    }

    public static synchronized boolean isAvailable() {
        ensureInit();
        return available;
    }

    private static synchronized void ensureInit() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> moduleManager = Class.forName("xaeroplus.module.ModuleManager");
            Class<?> lavaClass = Class.forName("xaeroplus.module.impl.LavaColumns");
            Class<?> liquidClass = Class.forName("xaeroplus.module.impl.LiquidNewChunks");

            Method getModule = moduleManager.getMethod("getModule", Class.class);
            lavaColumns = getModule.invoke(null, lavaClass);
            liquidNewChunks = getModule.invoke(null, liquidClass);

            Class<?> cacheInstance = Class.forName("xaeroplus.feature.highlights.SavableHighlightCacheInstance");
            cacheGet = cacheInstance.getMethod("get");

            Class<?> cache = Class.forName("xaeroplus.feature.highlights.ChunkHighlightCache");
            for (Method m : cache.getMethods()) {
                if (m.getName().equals("getCacheMap") && m.getParameterCount() == 1) {
                    getCacheMap = m;
                    break;
                }
            }

            try {
                Class<?> plusModule = Class.forName("xaeroplus.module.Module");
                isEnabled = plusModule.getMethod("isEnabled");
                enable = plusModule.getMethod("enable");
                disable = plusModule.getMethod("disable");
            } catch (Throwable ignored) {
                isEnabled = null;
                enable = null;
                disable = null;
            }

            available = lavaColumns != null && liquidNewChunks != null && cacheGet != null && getCacheMap != null;

            // 新旧区块判断（藏匿点查找用），失败不影响上面的功能
            try {
                Class<?> paletteClass = Class.forName("xaeroplus.module.impl.PaletteNewChunks");
                Class<?> oldClass = Class.forName("xaeroplus.module.impl.OldChunks");

                paletteNewChunks = getModule.invoke(null, paletteClass);
                oldChunks = getModule.invoke(null, oldClass);

                for (Method m : paletteClass.getMethods()) {
                    if (m.getName().equals("isNewChunk") && m.getParameterCount() == 3) isNewChunk = m;
                }
                for (Method m : oldClass.getMethods()) {
                    if (m.getName().equals("isOldChunk") && m.getParameterCount() == 3) isOldChunk = m;
                }
            } catch (Throwable ignored) {
                paletteNewChunks = null;
                oldChunks = null;
            }
        } catch (Throwable ignored) {
            available = false;
        }
    }

    private static Long2LongMap cacheMap(Object module, String fieldName, RegistryKey<World> dimension) {
        if (!available || module == null || dimension == null) return null;

        try {
            Field field = module.getClass().getField(fieldName);
            Object instance = field.get(module);
            if (instance == null) return null;

            Object cache = cacheGet.invoke(instance);
            if (cache == null) return null;

            return (Long2LongMap) getCacheMap.invoke(cache, dimension);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Long2LongMap lavaColumns(RegistryKey<World> dimension) {
        return cacheMap(lavaColumns, "lavaColumnsCache", dimension);
    }

    public static Long2LongMap newChunks(RegistryKey<World> dimension) {
        return cacheMap(liquidNewChunks, "newChunksCache", dimension);
    }

    public static Long2LongMap inverseNewChunks(RegistryKey<World> dimension) {
        return cacheMap(liquidNewChunks, "inverseNewChunksCache", dimension);
    }

    /** XaeroPlus 判定「这个区块是 1.19+ 新生成的」。读不到时返回 false。 */
    public static boolean isNewChunk(int chunkX, int chunkZ, RegistryKey<World> dimension) {
        ensureInit();
        if (isNewChunk == null || paletteNewChunks == null || dimension == null) return false;

        try {
            return (Boolean) isNewChunk.invoke(paletteNewChunks, chunkX, chunkZ, dimension);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** XaeroPlus 判定「这个区块是 1.12 时期的老区块」。读不到时返回 false。 */
    public static boolean isOldChunk(int chunkX, int chunkZ, RegistryKey<World> dimension) {
        ensureInit();
        if (isOldChunk == null || oldChunks == null || dimension == null) return false;

        try {
            return (Boolean) isOldChunk.invoke(oldChunks, chunkX, chunkZ, dimension);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * XaeroPlus 的 LavaColumns / LiquidNewChunks 是否都开着。
     *
     * @return null 表示读不到（版本差异），true/false 才是确定状态
     */
    public static Boolean cachesEnabled() {
        ensureInit();
        if (!available || isEnabled == null) return null;

        try {
            boolean lava = (Boolean) isEnabled.invoke(lavaColumns);
            boolean liquid = (Boolean) isEnabled.invoke(liquidNewChunks);
            return lava && liquid;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 确保 XaeroPlus 的 LavaColumns / LiquidNewChunks 处于开启状态（只打开原本关着的）。
     * 这两个模块不启用时缓存永远不会被填充。
     *
     * @return 本次实际被打开的模块显示名；已经开着的不会重复开启
     */
    public static List<String> enableCaches() {
        ensureInit();
        List<String> turnedOn = new ArrayList<>();
        if (!available || isEnabled == null || enable == null) return turnedOn;

        try {
            if (!(Boolean) isEnabled.invoke(lavaColumns)) {
                enable.invoke(lavaColumns);
                if (Boolean.TRUE.equals(isEnabled.invoke(lavaColumns))) {
                    turnedOn.add("Lava Columns");
                    if (!selfEnabled.contains("Lava Columns")) selfEnabled.add("Lava Columns");
                }
            }

            if (!(Boolean) isEnabled.invoke(liquidNewChunks)) {
                enable.invoke(liquidNewChunks);
                if (Boolean.TRUE.equals(isEnabled.invoke(liquidNewChunks))) {
                    turnedOn.add("Liquid New Chunks");
                    if (!selfEnabled.contains("Liquid New Chunks")) selfEnabled.add("Liquid New Chunks");
                }
            }
        } catch (Throwable ignored) {
            // 版本差异时静默失败，由 cachesEnabled() 的返回值兜底提示
        }

        return turnedOn;
    }

    /**
     * 关闭本模块时调用：只还原「当初被我们打开」的那几个 XaeroPlus 模块，
     * 你原本就开着的不会被关掉。
     *
     * @return 本次实际被关闭的模块显示名
     */
    public static List<String> disableCaches() {
        ensureInit();
        List<String> turnedOff = new ArrayList<>();
        if (!available || isEnabled == null || disable == null || selfEnabled.isEmpty()) {
            selfEnabled.clear();
            return turnedOff;
        }

        try {
            if (selfEnabled.contains("Lava Columns") && (Boolean) isEnabled.invoke(lavaColumns)) {
                disable.invoke(lavaColumns);
                if (Boolean.FALSE.equals(isEnabled.invoke(lavaColumns))) turnedOff.add("Lava Columns");
            }

            if (selfEnabled.contains("Liquid New Chunks") && (Boolean) isEnabled.invoke(liquidNewChunks)) {
                disable.invoke(liquidNewChunks);
                if (Boolean.FALSE.equals(isEnabled.invoke(liquidNewChunks))) turnedOff.add("Liquid New Chunks");
            }
        } catch (Throwable ignored) {
            // 静默失败
        }

        selfEnabled.clear();
        return turnedOff;
    }
}
