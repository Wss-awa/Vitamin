package dev.comet.xaeroscanner;

import dev.comet.xaeroscanner.modules.BetterStashFinder;
import dev.comet.xaeroscanner.modules.ElytraJump;
import dev.comet.xaeroscanner.modules.HellHighwayMaintainer;
import dev.comet.xaeroscanner.modules.AutoLogModule;
import dev.comet.xaeroscanner.modules.AutoPilot;
import dev.comet.xaeroscanner.modules.SettingsModule;
import dev.comet.xaeroscanner.modules.MushroomFinderModule;
import dev.comet.xaeroscanner.modules.Pitch40Tool;
import dev.comet.xaeroscanner.modules.XaeroScannerModule;
import dev.comet.xaeroscanner.modules.searcharea.SearchArea;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

/**
 * Meteor addon 入口。
 * fabric.mod.json 的 entrypoints["meteor-addon"] 指向这里。
 */
public class XaeroScannerAddon extends MeteorAddon {

    public static final Category CATEGORY = new Category("Vitamin", new ItemStack(Items.COMPASS));

    public XaeroScannerAddon() {
        name = "Vitamin";
        authors = new String[]{"W_ss_"};
    }

    @Override
    public void onInitialize() {
        MeteorClient.LOG.info("Initializing Vitamin addon");

        Modules.get().add(new XaeroScannerModule());
        Modules.get().add(new Pitch40Tool());
        Modules.get().add(new SearchArea());
        Modules.get().add(new BetterStashFinder());
        Modules.get().add(new ElytraJump());
        Modules.get().add(new AutoLogModule());
        Modules.get().add(new MushroomFinderModule());
        Modules.get().add(new HellHighwayMaintainer());
        Modules.get().add(new AutoPilot());
        Modules.get().add(new SettingsModule());

        MeteorClient.EVENT_BUS.subscribe(new StartupApplier());
    }


    /** 启动后第一 tick：应用排序，并按「开启杂项」的状态显示/隐藏杂项模块。 */
    private static final class StartupApplier {
        private boolean done;

        @EventHandler
        private void onTick(TickEvent.Post event) {
            if (done) return;
            done = true;

            SettingsModule settings = Modules.get().get(SettingsModule.class);
            if (settings == null) return;

            settings.applyOrder();
            settings.applyHidden(!settings.isMiscEnabled());
        }
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "dev.comet.xaeroscanner";
    }
}
