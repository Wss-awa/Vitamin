package dev.comet.xaeroscanner.utils;

import meteordevelopment.meteorclient.utils.misc.input.Input;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

import javax.net.ssl.HttpsURLConnection;
import java.io.OutputStream;
import java.net.URL;

/**
 * 从 jefff-mod 的 com.stash.hunt.Utils 里挑出本插件用得到的部分。
 */
public final class Utils {

    private Utils() {
    }

    /**
     * 放一个烟花（给 Pitch40 工具用）。
     * 只在主手/副手已经是烟花时使用，不做快捷栏切换，避免槽位与服务端不一致被回弹。
     *
     * @return 200 表示成功；-1 表示手上没有烟花
     */
    public static int firework(MinecraftClient mc) {
        if (mc.player == null || mc.interactionManager == null) return -1;

        if (mc.player.getOffHandStack().isOf(Items.FIREWORK_ROCKET)) {
            mc.interactionManager.interactItem(mc.player, Hand.OFF_HAND);
            mc.player.swingHand(Hand.OFF_HAND);
            return 200;
        }

        if (mc.player.getMainHandStack().isOf(Items.FIREWORK_ROCKET)) {
            mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            mc.player.swingHand(Hand.MAIN_HAND);
            return 200;
        }

        return -1;
    }
    /** 模拟按住/松开某个按键（同时同步 Meteor 的 Input 状态）。 */
    public static void setPressed(KeyBinding key, boolean pressed) {
        key.setPressed(pressed);
        Input.setKeyState(key, pressed);
    }

    /** 发一条 Discord webhook（失败静默）。移植自 jefff-mod 的 Utils.sendWebhook。 */
    public static void sendWebhook(String webhookURL, String title, String message, String pingID, String playerName) {
        if (webhookURL == null || webhookURL.isBlank()) return;

        String json = "{\"embeds\": [{\"title\": \"" + title
                + "\",\"description\": \"" + message
                + "\",\"color\": 15258703,\"footer\": {\"text\": \"From: "
                + playerName + "\"}}]}";
        sendRequest(webhookURL, json);

        if (pingID != null && !pingID.isBlank()) {
            sendRequest(webhookURL, "{\"content\": \"<@" + pingID + ">\"}");
        }
    }

    /** 发一条已经拼好的 JSON webhook。 */
    public static void sendWebhook(String webhookURL, String jsonObject, String pingID) {
        if (webhookURL == null || webhookURL.isBlank()) return;

        sendRequest(webhookURL, jsonObject);

        if (pingID != null && !pingID.isBlank()) {
            sendRequest(webhookURL, "{\"content\": \"<@" + pingID + ">\"}");
        }
    }

    private static void sendRequest(String webhookURL, String json) {
        try {
            HttpsURLConnection con = (HttpsURLConnection) new URL(webhookURL).openConnection();
            con.addRequestProperty("Content-Type", "application/json");
            con.addRequestProperty("User-Agent", "Mozilla");
            con.setDoOutput(true);
            con.setRequestMethod("POST");

            try (OutputStream stream = con.getOutputStream()) {
                stream.write(json.getBytes());
                stream.flush();
            }

            con.getInputStream().close();
            con.disconnect();
        } catch (Exception ignored) {
        }
    }
}
