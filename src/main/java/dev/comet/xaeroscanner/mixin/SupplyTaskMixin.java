package dev.comet.xaeroscanner.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 修 Rust Elytra Client 的"末影箱疑似打开失败"。
 *
 * RST 的判定链：
 *   WaitForScreen(名称) 循环 20 次调用 ContainerScreenChecker(名称)
 *   ContainerScreenChecker 要求：当前界面是 HandledScreen
 *                              且 标题 equalsIgnoreCase(名称)
 *                              且 前 27 格至少一个非空
 *   20 次都失败 → throw 名称 + "疑似打开失败"
 *
 * 这里做三件事：
 *   1. 打印实际界面标题和期望名称，方便排查
 *   2. 标题匹配就通过（不再要求非空）
 *   3. 把等待次数 20 → 120（约 6 秒），照顾高延迟
 */
@Mixin(targets = "dev.rstminecraft.SupplyTask", remap = false)
public class SupplyTaskMixin {

    private static String vitamin$lastLogged = "";

    @Inject(
            method = "ContainerScreenChecker(Lnet/minecraft/class_310;Ljava/lang/String;)Lnet/minecraft/class_465;",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void vitamin$relaxEnderChestCheck(MinecraftClient client, String name,
                                                     CallbackInfoReturnable<HandledScreen> cir) {
        if (client == null) return;

        if (!(client.currentScreen instanceof HandledScreen<?> handled)) {
            String key = "noscreen|" + client.currentScreen;

            if (!key.equals(vitamin$lastLogged)) {
                vitamin$lastLogged = key;
                System.out.println("[Vitamin] 容器检查 -> 期望: " + name + " ; 当前不是容器界面: " + client.currentScreen);
            }

            return;
        }

        String title = handled.getTitle().getString();
        int slots = handled.getScreenHandler().slots.size();

        String key = name + "|" + title + "|" + slots;

        if (!key.equals(vitamin$lastLogged)) {
            vitamin$lastLogged = key;
            System.out.println("[Vitamin] 容器检查 -> 期望: " + name
                    + " ; 界面标题: " + title
                    + " ; 槽位数: " + slots
                    + " ; 界面类: " + handled.getClass().getSimpleName());
        }

        // 1) 标题匹配（原版行为）
        if (name != null && name.equalsIgnoreCase(title)) {
            cir.setReturnValue((HandledScreen) handled);
            return;
        }

        // 2) 标题对不上但容量像容器：末影箱/大箱子 = 63 格，玩家背包 = 46 格
        if (slots >= 54) {
            cir.setReturnValue((HandledScreen) handled);
        }
    }

    @ModifyConstant(
            method = "WaitForScreen(Lnet/minecraft/class_310;Ljava/lang/String;)Lnet/minecraft/class_465;",
            constant = @Constant(intValue = 20),
            require = 0,
            remap = false
    )
    private static int vitamin$longerWait(int original) {
        return 120;
    }
}
