package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 设置：插件全局选项。
 *
 *  - 排序：Vitamin 分类里模块的显示顺序
 *  - 开启杂项：是否显示被收进杂项的模块
 *  - 杂项模块：哪些模块属于杂项
 *
 * 隐藏原理：把这些模块从 Vitamin 分组挪到一个「未注册的分类」里。
 * 未注册的分类不会被 ClickGUI 遍历，所以界面看不到；
 * 而 Meteor 保存配置用的是 moduleInstances，所以设置不会丢。
 */
public class SettingsModule extends Module {

    private static final String ORDER_DEFAULT =
            "设置,自动路径追踪,无人驾驶,跳跳虎,Pitch40工具,区域搜索,更好的藏匿点查找,智能Log,蘑菇岛定位,地狱高速维护";

    private static final String MISC_DEFAULT = "地狱高速维护";

    private static final String MISC_OLD_DEFAULT = "Pitch40工具,区域搜索,更好的藏匿点查找,蘑菇岛定位,智能Log";

    /** 未注册的隐藏分类：ClickGUI 不会显示它。 */
    private static final Category HIDDEN_CATEGORY = new Category("VitaminHidden");

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<String> order = sgGeneral.add(new StringSetting.Builder()
            .name("排序")
            .description("模块显示顺序，用逗号分隔模块名。没列出的排在最后。")
            .defaultValue(ORDER_DEFAULT)
            .onChanged(v -> applyOrder())
            .build());

    private final Setting<Boolean> miscEnabled = sgGeneral.add(new BoolSetting.Builder()
            .name("开启杂项")
            .description("开启后显示被收进「杂项」的模块；关闭时它们在界面里看不到。")
            .defaultValue(false)
            .onChanged(v -> applyHidden(!v))
            .build());

    private final Setting<String> miscModules = sgGeneral.add(new StringSetting.Builder()
            .name("杂项模块")
            .description("要收进杂项的模块名，用逗号分隔。")
            .defaultValue(MISC_DEFAULT)
            .onChanged(v -> applyHidden(!miscEnabled.get()))
            .build());

    public SettingsModule() {
        super(XaeroScannerAddon.CATEGORY, "设置", "");
    }

    @Override
    public void onActivate() {
        if (miscModules.get().trim().equals(MISC_OLD_DEFAULT)) {
            miscModules.set(MISC_DEFAULT);
        }

        applyHidden(!miscEnabled.get());
        applyOrder();
    }

    public boolean isMiscEnabled() {
        return miscEnabled.get();
    }

    private static List<String> split(String text) {
        return new ArrayList<>(Arrays.asList(text.split("[,，\\s]+")));
    }

    /** 按「排序」重排 Vitamin 分组。 */
    public void applyOrder() {
        try {
            List<Module> group = Modules.get().getGroup(XaeroScannerAddon.CATEGORY);

            if (group == null || group.isEmpty()) return;

            List<String> wanted = split(order.get());

            Map<String, Integer> rank = new HashMap<>();
            for (int i = 0; i < wanted.size(); i++) {
                rank.putIfAbsent(wanted.get(i), i);
            }

            group.sort(Comparator.comparingInt(m -> rank.getOrDefault(m.name, 999)));
        } catch (Throwable ignored) {
        }

        notifyRefresh();
    }

    /** hide = true 时把杂项模块挪到隐藏分类；false 时挪回来。 */
    public void applyHidden(boolean hide) {
        try {
            List<String> names = split(miscModules.get());

            List<Module> vitamin = Modules.get().getGroup(XaeroScannerAddon.CATEGORY);
            List<Module> hiddenGroup = Modules.get().getGroup(HIDDEN_CATEGORY);

            int moved = 0;

            for (Module module : new ArrayList<>(Modules.get().getAll())) {
                if (module.category != XaeroScannerAddon.CATEGORY) continue;
                if (!names.contains(module.name)) continue;

                if (hide) {
                    if (vitamin.remove(module)) moved++;
                    if (!hiddenGroup.contains(module)) hiddenGroup.add(module);
                } else {
                    if (hiddenGroup.remove(module)) moved++;
                    if (!vitamin.contains(module)) vitamin.add(module);
                }
            }

            info("杂项：隐藏=%s，移动了 %d 个", hide, moved);
        } catch (Throwable e) {
            warning("切换杂项失败: %s", e);
        }

        notifyRefresh();
    }

    /** 提示用户重新打开界面（Meteor 的列表在界面创建时构建，无法原地刷新）。 */
    private static void notifyRefresh() {
        try {
            MinecraftClient client = MinecraftClient.getInstance();

            if (client.currentScreen == null) return;

            if (client.currentScreen.getClass().getName()
                    .startsWith("meteordevelopment.meteorclient.gui.screens.")
                    && client.inGameHud != null) {
                client.inGameHud.getChatHud().addMessage(
                        Text.literal("§9[Vitamin] §f已保存，关闭并重新打开界面后生效。"));
            }
        } catch (Throwable ignored) {
        }
    }
}
