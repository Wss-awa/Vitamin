package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.utils.Utils;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.movement.elytrafly.ElytraFlightModes;
import meteordevelopment.meteorclient.systems.modules.movement.elytrafly.ElytraFly;
import meteordevelopment.meteorclient.utils.player.FindItemResult;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

/**
 * 移植自 jefff-mod 的 com.stash.hunt.modules.Pitch40Util（显示名 "Pitch40 工具"）。
 *
 * 作用：把 Meteor 的 ElytraFly 强制切到 Pitch40 模式，并在每次爬到最高点时重设上下边界，
 * 让鞘翅一直保持在 40 度俯仰的上升/下降循环里；速度太低时自动补烟花。
 */
public class Pitch40Tool extends Module {

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<Boolean> autoBoundAdjust = sgGeneral.add(new BoolSetting.Builder()
            .name("自动调整边界")
            .description("自动调整边界以持续爬升。适合修复重连或卡顿后掉高的问题。")
            .defaultValue(true)
            .build());

    private final Setting<Double> boundGap = sgGeneral.add(new DoubleSetting.Builder()
            .name("边界间隔")
            .description("上下边界的间隔。重连时使用，或开启自动调整边界后到达最高点时使用。")
            .defaultValue(60.0)
            .min(0.0)
            .sliderRange(0.0, 100.0)
            .build());

    private final Setting<Boolean> autoFirework = sgGeneral.add(new BoolSetting.Builder()
            .name("自动烟花")
            .description("速度过低时自动使用烟花。")
            .defaultValue(true)
            .build());

    private final Setting<Double> velocityThreshold = sgGeneral.add(new DoubleSetting.Builder()
            .name("速度阈值")
            .description("上升时速度低于该值才会放烟花。")
            .defaultValue(-0.05)
            .sliderRange(-0.5, 1.0)
            .visible(autoFirework::get)
            .build());

    private final Setting<Integer> fireworkCooldownTicks = sgGeneral.add(new IntSetting.Builder()
            .name("冷却刻数")
            .description("使用烟花后的冷却（刻）。")
            .defaultValue(10)
            .min(0)
            .sliderRange(0, 100)
            .visible(autoFirework::get)
            .build());

    private final Setting<Boolean> replaceElytra = sgGeneral.add(new BoolSetting.Builder()
            .name("自动更换鞘翅")
            .description("身上鞘翅耐久过低时，自动从背包换一件新的。")
            .defaultValue(true)
            .build());

    private final Setting<Integer> durabilityThreshold = sgGeneral.add(new IntSetting.Builder()
            .name("耐久阈值")
            .description("鞘翅剩余耐久低于该值时触发更换。")
            .defaultValue(10)
            .min(1)
            .sliderRange(1, 200)
            .visible(replaceElytra::get)
            .build());

    private ElytraFly elytraFly;
    private Setting<ElytraFlightModes> elytraFlyMode;
    private Setting<Double> upperBounds;
    private Setting<Double> lowerBounds;
    private Setting<Boolean> elytraReplace;
    private Boolean oldElytraReplace;

    private ElytraFlightModes oldValue;
    private int fireworkCooldown = 0;
    private boolean goingUp = true;
    private int replaceCooldown = 0;

    public Pitch40Tool() {
        super(XaeroScannerAddon.CATEGORY, "Pitch40工具",
                "重连时保持 40 度俯仰，并在每次爬升到最高点时设置你的边界。");
    }

    @SuppressWarnings("unchecked")
    @Override
    public void onActivate() {
        elytraFly = Modules.get().get(ElytraFly.class);
        if (elytraFly == null) {
            error("找不到 ElytraFly 模块。");
            toggle();
            return;
        }

        elytraFlyMode = (Setting<ElytraFlightModes>) elytraFly.settings.get("mode");
        upperBounds = (Setting<Double>) elytraFly.settings.get("pitch40-upper-bounds");
        lowerBounds = (Setting<Double>) elytraFly.settings.get("pitch40-lower-bounds");

        if (elytraFlyMode == null || upperBounds == null || lowerBounds == null) {
            error("ElytraFly 的结构和预期不一致，无法接管。");
            toggle();
            return;
        }

        oldValue = elytraFlyMode.get();
        elytraFlyMode.set(ElytraFlightModes.Pitch40);

        // 接管鞘翅替换：Pitch40 开着时关掉 ElytraFly 自带的替换，避免两边抢着换
        elytraReplace = (Setting<Boolean>) elytraFly.settings.get("elytra-replace");
        if (elytraReplace != null) {
            oldElytraReplace = elytraReplace.get();
            if (Boolean.TRUE.equals(oldElytraReplace)) {
                elytraReplace.set(false);
                info("已暂停 ElytraFly 的鞘翅替换。");
            }
        }
    }

    @Override
    public void onDeactivate() {
        if (elytraFly == null) return;

        if (elytraFly.isActive()) elytraFly.toggle();
        if (oldValue != null && elytraFlyMode != null) elytraFlyMode.set(oldValue);

        // 还原 ElytraFly 的鞘翅替换开关
        if (elytraReplace != null && oldElytraReplace != null) {
            elytraReplace.set(oldElytraReplace);
            oldElytraReplace = null;
        }
    }

    private void resetBounds() {
        double y = mc.player.getY();
        upperBounds.set(y - 5.0);
        lowerBounds.set(y - 5.0 - boundGap.get());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || elytraFly == null || elytraFlyMode == null) return;

        if (elytraFly.isActive()) {
            if (fireworkCooldown > 0) fireworkCooldown--;

            if (replaceElytra.get()) tryReplaceElytra();

            if (autoBoundAdjust.get() && mc.player.getY() <= lowerBounds.get() - 10.0) {
                resetBounds();
                return;
            }

            if (mc.player.getPitch() == -40.0F) {
                goingUp = true;

                if (autoFirework.get()
                        && mc.player.getVelocity().y < velocityThreshold.get()
                        && mc.player.getY() < upperBounds.get()
                        && fireworkCooldown == 0) {
                    int launchStatus = Utils.firework(mc);
                    if (launchStatus >= 0) fireworkCooldown = fireworkCooldownTicks.get();
                }
            } else if (autoBoundAdjust.get() && goingUp && mc.player.getVelocity().y <= 0.0) {
                goingUp = false;
                resetBounds();
            }
        } else if (!mc.player.getAbilities().flying) {
            elytraFly.toggle();
            resetBounds();
        }
    }

    /** 鞘翅剩余耐久低于阈值时，从背包找一件替换到胸甲槽（38）。 */
    private void tryReplaceElytra() {
        if (replaceCooldown > 0) {
            replaceCooldown--;
            return;
        }

        ItemStack chest = mc.player.getEquippedStack(EquipmentSlot.CHEST);
        if (!chest.isOf(Items.ELYTRA)) return;

        int remaining = chest.getMaxDamage() - chest.getDamage();
        if (remaining > durabilityThreshold.get()) return;

        FindItemResult spare = InvUtils.find(stack ->
                stack.isOf(Items.ELYTRA) && stack.getMaxDamage() - stack.getDamage() > durabilityThreshold.get());
        if (!spare.found()) return;

        // toArmor(1) == 胸甲槽（39=头盔, 38=胸甲, 37=腿, 36=靴子）
        InvUtils.move().from(spare.slot()).toArmor(1);
        replaceCooldown = 20;

        info("鞘翅剩余耐久 %d，已自动更换。", remaining);
    }
}
