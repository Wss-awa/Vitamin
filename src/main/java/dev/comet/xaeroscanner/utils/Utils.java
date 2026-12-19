package dev.comet.xaeroscanner.utils;

import meteordevelopment.meteorclient.utils.misc.input.Input;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;

import javax.net.ssl.HttpsURLConnection;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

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

    /**
     * 通过 OneBot v11 HTTP 接口发送消息（NapCat / LLOneBot 等）。
     *
     * @param apiBase 服务地址，例如 http://127.0.0.1:3000
     * @param token   OneBot HTTP access token，可为空
     * @param group   true=群聊（send_group_msg），false=私聊（send_private_msg）
     * @param targetId 群号或 QQ 号
     * @param atId     群聊时 @ 的 QQ 号，可为空
     */
    public static void sendOneBotMessage(String apiBase, String token, boolean group,
                                         String targetId, String atId, String text) {
        try {
            String base = apiBase == null ? "" : apiBase.trim();
            while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            if (base.isEmpty()) return;

            long id = Long.parseLong(targetId.trim());
            String action = group ? "/send_group_msg" : "/send_private_msg";

            StringBuilder json = new StringBuilder();
            json.append('{').append(group ? "\"group_id\":" : "\"user_id\":" ).append(id)
                    .append(",\"message\":");

            if (group && atId != null && !atId.isBlank()) {
                long at = Long.parseLong(atId.trim());
                json.append("[{\"type\":\"at\",\"data\":{\"qq\":\"").append(at)
                        .append("\"}},{\"type\":\"text\",\"data\":{\"text\":\" ")
                        .append(escapeJson(text)).append("\"}}]");
            } else {
                json.append('"').append(escapeJson(text)).append('"');
            }
            json.append('}');

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + action))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.toString(), StandardCharsets.UTF_8));

            if (token != null && !token.isBlank()) {
                builder.header("Authorization", "Bearer " + token.trim());
            }

            HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                System.out.println("[Vitamin] QQ 通知发送失败: HTTP " + response.statusCode() + " " + response.body());
            }
        } catch (Throwable e) {
            System.out.println("[Vitamin] QQ 通知发送失败: " + e);
        }
    }

    private static String escapeJson(String text) {
        if (text == null) return "";

        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);

            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }

        return sb.toString();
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
