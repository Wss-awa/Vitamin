package dev.comet.xaeroscanner.modules.searcharea;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.modules.searcharea.modes.Rectangle;
import dev.comet.xaeroscanner.modules.searcharea.modes.Spiral;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.settings.BlockPosSetting;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.util.math.BlockPos;

/**
 * 移植自 jefff-mod 的 com.stash.hunt.modules.searcharea.SearchArea（显示名 "区域搜索"）。
 *
 * 以矩形或螺旋方式自动走路加载区块，用来配合藏匿点查找 / 地图保存。
 * 进度会存到 <游戏目录>/meteor-client/search-area/<保存名称>/<模式>.properties。
 */
public class SearchArea extends Module {

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<SearchAreaModes> chunkLoadMode = sgGeneral.add(new EnumSetting.Builder<SearchAreaModes>()
            .name("模式")
            .description("区块加载模式。")
            .defaultValue(SearchAreaModes.Rectangle)
            .onModuleActivated(mode -> onModeChanged(mode.get()))
            .onChanged(this::onModeChanged)
            .build());

    public final Setting<BlockPos> startPos = sgGeneral.add(new BlockPosSetting.Builder()
            .name("起点坐标")
            .description("矩形起始坐标，忽略 Y 轴。")
            .defaultValue(new BlockPos(0, 0, 0))
            .visible(() -> chunkLoadMode.get() == SearchAreaModes.Rectangle)
            .build());

    public final Setting<BlockPos> targetPos = sgGeneral.add(new BlockPosSetting.Builder()
            .name("终点坐标")
            .description("矩形结束坐标，忽略 Y 轴。")
            .defaultValue(new BlockPos(0, 0, 0))
            .visible(() -> chunkLoadMode.get() == SearchAreaModes.Rectangle)
            .build());

    /** 文本输入：每条区块路径之间的间隔区块数。 */
    public final Setting<String> rowGap = sgGeneral.add(new StringSetting.Builder()
            .name("间隔区块")
            .description("每条区块路径之间的间隔区块数，直接输入整数（1 ~ 1000）。")
            .defaultValue("12")
            .build());

    /** 把「间隔区块」的文本解析成整数，非法输入时回退到 12。 */
    public int rowGapValue() {
        try {
            int value = Integer.parseInt(rowGap.get().trim());
            return Math.max(1, Math.min(1000, value));
        } catch (NumberFormatException e) {
            return 12;
        }
    }

    public final Setting<String> saveLocation = sgGeneral.add(new StringSetting.Builder()
            .name("保存名称")
            .description("保存数据用的文件夹名，留空则不保存。")
            .defaultValue("")
            .build());

    public final Setting<Boolean> disconnectOnCompletion = sgGeneral.add(new BoolSetting.Builder()
            .name("完成后断开")
            .description("路径完成后是否断开。断开时会关闭自动重连。")
            .defaultValue(false)
            .visible(() -> chunkLoadMode.get() == SearchAreaModes.Rectangle)
            .build());

    private SearchAreaMode currentMode = new Rectangle(this);

    public SearchArea() {
        super(XaeroScannerAddon.CATEGORY, "区域搜索",
                "以矩形方式加载到你指定点的区块，或从你身上无限螺旋加载。配合藏匿点查找或其它地图保存 mod 使用。");
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WVerticalList list = theme.verticalList();

        WButton clear = list.add(theme.button("清除当前进度")).widget();
        clear.action = () -> currentMode.clear();

        WButton clearAll = list.add(theme.button("清除全部进度")).widget();
        clearAll.action = () -> currentMode.clearAll();

        return list;
    }

    @Override
    public void onActivate() {
        if (currentMode != null) currentMode.onActivate();
    }

    @Override
    public void onDeactivate() {
        if (currentMode != null) currentMode.onDeactivate();
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (currentMode != null) currentMode.onTick();
    }

    private void onModeChanged(SearchAreaModes mode) {
        if (mode == null) return;

        switch (mode) {
            case Rectangle -> currentMode = new Rectangle(this);
            case Spiral -> currentMode = new Spiral(this);
        }

        // 模块已经在跑的时候切模式，新实例必须补一次启动；启动读配置时还没有玩家，跳过
        if (isActive() && mc.player != null && currentMode != null) currentMode.onActivate();
    }
}
