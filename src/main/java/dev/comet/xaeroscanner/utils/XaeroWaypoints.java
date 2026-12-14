package dev.comet.xaeroscanner.utils;

import net.fabricmc.loader.api.FabricLoader;
import xaero.common.minimap.waypoints.Waypoint;
import xaero.hud.minimap.BuiltInHudModules;
import xaero.hud.minimap.module.MinimapSession;
import xaero.hud.minimap.waypoint.set.WaypointSet;
import xaero.hud.minimap.world.MinimapWorld;
import xaero.map.mods.SupportMods;

/**
 * 往 Xaero 小地图/世界地图写航点。
 * 逻辑照搬 jefff-mod 的 BetterStashFinder：取当前世界的 WaypointSet，加一个 S 标记的航点。
 *
 * 所有调用都要用 try/catch(Throwable) 包住：没装 Xaero 时这个类加载会抛 NoClassDefFoundError。
 */
public final class XaeroWaypoints {

    private XaeroWaypoints() {
    }

    public static boolean available() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader.isModLoaded("xaerominimap") && loader.isModLoaded("xaeroworldmap");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 添加航点；同名坐标已存在则跳过。 */
    public static void add(int x, int z, String name, int color) {
        add(x, z, name, "S", color, 70);
    }

    /** 添加自定义符号/高度的航点；同坐标已存在则跳过。 */
    public static void add(int x, int z, String name, String symbol, int color, int y) {
        WaypointSet set = currentSet();
        if (set == null) return;
        if (find(set, x, z) != null) return;

        Waypoint waypoint = new Waypoint(x, y, z, name, symbol, color);
        waypoint.setTemporary(false);
        waypoint.setYIncluded(false);

        set.add(waypoint);
        refresh();
    }

    /** 移除该坐标的航点。 */
    public static void remove(int x, int z) {
        WaypointSet set = currentSet();
        if (set == null) return;

        Waypoint existing = find(set, x, z);
        if (existing == null) return;

        set.remove(existing);
        refresh();
    }

    public static void clearAll() {
        WaypointSet set = currentSet();
        if (set == null) return;

        set.clear();
        refresh();
    }

    private static Waypoint find(WaypointSet set, int x, int z) {
        for (Waypoint waypoint : set.getWaypoints()) {
            if (waypoint.getX() == x && waypoint.getZ() == z) return waypoint;
        }

        return null;
    }

    private static WaypointSet currentSet() {
        MinimapSession session = BuiltInHudModules.MINIMAP.getCurrentSession();
        if (session == null) return null;

        MinimapWorld world = session.getWorldManager().getCurrentWorld();
        return world == null ? null : world.getCurrentWaypointSet();
    }

    private static void refresh() {
        SupportingRefresh();
    }

    private static void SupportingRefresh() {
        if (SupportMods.xaeroMinimap != null) {
            SupportMods.xaeroMinimap.requestWaypointsRefresh();
        }
    }
}
