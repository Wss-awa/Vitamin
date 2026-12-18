package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EntityTypeListSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.ItemListSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.misc.AutoReconnect;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ChatMessageC2SPacket;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 移植自 Tanghulu 的 dev.tanghulu.addon.modules.AutoLog（显示名 "智能Log"）。
 *
 * 满足条件时自动断开连接，并把原因 / 坐标 / 视野内玩家写进断开消息和聊天栏。
 */
public class AutoLogModule extends Module {

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEntities = settings.createGroup("实体设置");
    private final SettingGroup sgLogging = settings.createGroup("日志设置");
    private final SettingGroup sgItems = settings.createGroup("自定义物品数量检测");

    private final Setting<Integer> health = sgGeneral.add(new IntSetting.Builder()
            .name("生命值阈值")
            .description("当生命值低于或等于此值时自动断开连接。设置为 0 禁用此功能。")
            .defaultValue(6)
            .range(0, 19)
            .sliderMax(19)
            .build());

    private final Setting<Boolean> lowYExit = sgGeneral.add(new BoolSetting.Builder()
            .name("低Y退出")
            .description("当 Y 坐标低于设定高度时自动断开连接（独立于玩家检测）。")
            .defaultValue(false)
            .build());

    private final Setting<Integer> lowYThreshold = sgGeneral.add(new IntSetting.Builder()
            .name("Y轴高度")
            .description("Y 坐标低于此值时断开连接（主世界最低 -64，下界最低 0）。")
            .defaultValue(0)
            .range(-64, 320)
            .sliderRange(-64, 320)
            .visible(lowYExit::get)
            .build());

    private final Setting<Boolean> onlyTrusted = sgGeneral.add(new BoolSetting.Builder()
            .name("仅信任玩家")
            .description("当不在好友列表中的玩家出现在渲染距离内时断开连接。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> smartToggle = sgGeneral.add(new BoolSetting.Builder()
            .name("智能切换")
            .description("低血量断线后禁用自动登出，治疗后会重新启用。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> toggleOff = sgGeneral.add(new BoolSetting.Builder()
            .name("使用后关闭")
            .description("使用后禁用自动登出模块。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> onlyWhenPlayersNearby = sgGeneral.add(new BoolSetting.Builder()
            .name("仅当有玩家时断开")
            .description("仅限制血量、非好友和实体检测；图腾和自定义物品检测始终独立生效。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> totemCheck = sgGeneral.add(new BoolSetting.Builder()
            .name("图腾检查")
            .description("图腾数量低于设定值时断开连接。")
            .defaultValue(false)
            .build());

    private final Setting<Integer> totemCount = sgGeneral.add(new IntSetting.Builder()
            .name("最少图腾数量")
            .description("图腾数量低于此值时断开连接。")
            .defaultValue(3)
            .range(0, 37)
            .sliderRange(0, 37)
            .visible(totemCheck::get)
            .build());

    private final Setting<Boolean> itemCheck = sgItems.add(new BoolSetting.Builder()
            .name("物品数量检测")
            .description("逐种统计背包、快捷栏和副手中的物品；任一种满足阈值时断开。")
            .defaultValue(false)
            .build());

    private final Setting<List<Item>> monitoredItems = sgItems.add(new ItemListSetting.Builder()
            .name("检测物品列表")
            .description("可自定义多种物品；空列表不触发，每种物品独立使用下方阈值。")
            .defaultValue(Items.FIREWORK_ROCKET)
            .visible(itemCheck::get)
            .build());

    private final Setting<Integer> itemThreshold = sgItems.add(new IntSetting.Builder()
            .name("物品数量阈值")
            .description("按单个物品数量统计，低于模式和高于模式均包含等于。")
            .defaultValue(16)
            .min(0)
            .sliderRange(0, 2304)
            .visible(itemCheck::get)
            .build());

    private final Setting<Boolean> itemAtLeast = sgItems.add(new BoolSetting.Builder()
            .name("数量达到上限时断开")
            .description("开启：数量大于或等于阈值触发；关闭：数量小于或等于阈值触发。")
            .defaultValue(false)
            .visible(itemCheck::get)
            .build());

    private final Setting<Set<EntityType<?>>> entities = sgEntities.add(new EntityTypeListSetting.Builder()
            .name("监控实体")
            .description("当指定实体出现在指定范围内时断开连接。")
            .defaultValue()
            .build());

    private final Setting<Boolean> useTotalCount = sgEntities.add(new BoolSetting.Builder()
            .name("使用总数计算")
            .description("在计算所有选定实体的总数或单独计算每种实体之间切换。")
            .defaultValue(true)
            .visible(() -> !entities.get().isEmpty())
            .build());

    private final Setting<Integer> combinedEntityThreshold = sgEntities.add(new IntSetting.Builder()
            .name("总数阈值")
            .description("触发断开连接前，附近选定实体的最小总数。")
            .defaultValue(10)
            .min(1)
            .sliderMax(32)
            .visible(() -> useTotalCount.get() && !entities.get().isEmpty())
            .build());

    private final Setting<Integer> individualEntityThreshold = sgEntities.add(new IntSetting.Builder()
            .name("单个实体阈值")
            .description("触发断开连接前，单个实体类型附近的最小数量。")
            .defaultValue(2)
            .min(1)
            .sliderMax(16)
            .visible(() -> !useTotalCount.get() && !entities.get().isEmpty())
            .build());

    private final Setting<Integer> range = sgEntities.add(new IntSetting.Builder()
            .name("检测范围")
            .description("实体距离你多近时触发断开连接。")
            .defaultValue(5)
            .min(1)
            .sliderMax(16)
            .visible(() -> !entities.get().isEmpty())
            .build());

    private final Setting<Boolean> logDisconnectReason = sgLogging.add(new BoolSetting.Builder()
            .name("记录断开原因")
            .description("记录断开连接的详细原因。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> logNearbyPlayers = sgLogging.add(new BoolSetting.Builder()
            .name("记录视野内玩家")
            .description("断开连接时报告视野内的所有玩家。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> logCoordinates = sgLogging.add(new BoolSetting.Builder()
            .name("记录坐标")
            .description("断开连接时记录当前坐标。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> logToChat = sgLogging.add(new BoolSetting.Builder()
            .name("聊天显示日志")
            .description("是否在聊天中显示详细的断开连接信息。")
            .defaultValue(true)
            .build());

    private final Object2IntMap<EntityType<?>> entityCounts = new Object2IntOpenHashMap<>();
    private final AutoLogModule.StaticListener staticListener = new AutoLogModule.StaticListener();

    public AutoLogModule() {
        super(XaeroScannerAddon.CATEGORY, "智能Log", "满足特定条件时自动断开连接，并报告视野内玩家和坐标。");
    }

    private boolean hasNonFriendPlayersNearby() {
        if (mc.world == null || mc.player == null) return false;

        for (PlayerEntity player : mc.world.getPlayers()) {
            if (!player.getUuid().equals(mc.player.getUuid())
                    && PlayerUtils.isWithin(player, 30.0)
                    && !Friends.get().isFriend(player)) {
                return true;
            }
        }

        return false;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        float hp = mc.player.getHealth();
        if (hp <= 0.0F) {
            toggle();
            return;
        }

        String reason = checkPersonalSafety();
        if (reason != null) {
            disconnect(reason);
            if (toggleOff.get() && isActive()) toggle();
            return;
        }

        if (lowYExit.get() && mc.player.getBlockY() < lowYThreshold.get()) {
            disconnect("Y 坐标低于 " + lowYThreshold.get() + " (当前: " + mc.player.getBlockY() + ")。");
            if (toggleOff.get()) toggle();
            return;
        }

        if (totemCheck.get()) {
            int totems = mc.player.getInventory().count(Items.TOTEM_OF_UNDYING);
            if (totems <= totemCount.get()) {
                disconnect("图腾数量低于 " + totemCount.get() + " (当前: " + totems + ")。");
                if (toggleOff.get()) toggle();
                return;
            }
        }

        if (onlyWhenPlayersNearby.get() && !hasNonFriendPlayersNearby()) return;

        if (hp <= health.get()) {
            disconnect("生命值低于 " + health.get() + "。");
            if (smartToggle.get()) {
                if (isActive()) toggle();
                enableHealthListener();
            } else if (toggleOff.get()) {
                toggle();
            }
            return;
        }

        checkTrustedAndEntities();
    }

    private void checkTrustedAndEntities() {
        if (!onlyTrusted.get() && entities.get().isEmpty()) return;
        if (mc.world == null || mc.player == null) return;

        if (onlyTrusted.get()) {
            for (Entity entity : mc.world.getEntities()) {
                if (!(entity instanceof PlayerEntity player)) continue;
                if (player.getUuid().equals(mc.player.getUuid())) continue;
                if (Friends.get().isFriend(player)) continue;

                disconnect(Text.literal("不受信任的玩家 '")
                        .append(Text.literal(player.getName().getString()).formatted(Formatting.RED))
                        .append(Text.literal("' 出现在渲染距离内。").formatted(Formatting.RESET)));

                if (toggleOff.get()) toggle();
                return;
            }
        }

        if (entities.get().isEmpty()) return;

        int total = 0;
        entityCounts.clear();

        for (Entity entity : mc.world.getEntities()) {
            if (!PlayerUtils.isWithin(entity, range.get())) continue;
            if (!entities.get().contains(entity.getType())) continue;

            total++;
            if (!useTotalCount.get()) {
                entityCounts.put(entity.getType(), entityCounts.getOrDefault(entity.getType(), 0) + 1);
            }
        }

        if (useTotalCount.get() && total >= combinedEntityThreshold.get()) {
            disconnect("范围内选定实体总数超过限制。");
            if (toggleOff.get()) toggle();
            return;
        }

        if (!useTotalCount.get()) {
            for (Object2IntMap.Entry<EntityType<?>> entry : entityCounts.object2IntEntrySet()) {
                if (entry.getIntValue() >= individualEntityThreshold.get()) {
                    disconnect("范围内 " + entry.getKey().getName().getString() + " 数量超过限制。");
                    if (toggleOff.get()) toggle();
                    return;
                }
            }
        }
    }

    private int countMonitoredItem(Item item) {
        if (mc.player == null) return 0;

        int count = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = mc.player.getInventory().getStack(i);
            if (stack.isOf(item)) count += stack.getCount();
        }

        ItemStack offhand = mc.player.getOffHandStack();
        if (offhand.isOf(item)) count += offhand.getCount();

        return count;
    }

    private String checkPersonalSafety() {
        if (!itemCheck.get()) return null;

        for (Item item : monitoredItems.get()) {
            int count = countMonitoredItem(item);
            boolean trigger = itemAtLeast.get() ? count >= itemThreshold.get() : count <= itemThreshold.get();

            if (trigger) {
                return "物品数量触发：" + item.getName().getString()
                        + "，当前 " + count + "，阈值 " + itemThreshold.get() + "。";
            }
        }

        return null;
    }

    private void disconnect(String reason) {
        disconnect(Text.literal(reason));
    }

    private void disconnect(Text reason) {
        MutableText message = Text.literal("[自动登出] ").append(reason);

        if (logToChat.get()) {
            info("=== 自动登出详细信息 ===");
            info("断开原因: " + reason.getString());

            if (logCoordinates.get()) {
                BlockPos pos = mc.player.getBlockPos();
                info("坐标: X=" + pos.getX() + ", Y=" + pos.getY() + ", Z=" + pos.getZ());
            }

            if (totemCheck.get()) {
                info("图腾数量: " + mc.player.getInventory().count(Items.TOTEM_OF_UNDYING));
            }

            if (logNearbyPlayers.get()) {
                List<String> players = getNearbyPlayersInfo();
                if (!players.isEmpty()) {
                    info("视野内玩家 (" + players.size() + "):");
                    for (String line : players) info("  " + line);
                } else {
                    info("视野内无其他玩家");
                }
            }

            info("========================");
        }

        if (logDisconnectReason.get()) {
            message.append(Text.literal("\n\n=== 详细信息 ===").formatted(Formatting.GRAY));

            if (logCoordinates.get()) {
                BlockPos pos = mc.player.getBlockPos();
                message.append(Text.literal("\n坐标: " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ())
                        .formatted(Formatting.WHITE));
            }

            if (totemCheck.get()) {
                message.append(Text.literal("\n图腾数量: " + mc.player.getInventory().count(Items.TOTEM_OF_UNDYING))
                        .formatted(Formatting.WHITE));
            }

            if (logNearbyPlayers.get()) {
                List<String> players = getNearbyPlayersInfo();
                if (!players.isEmpty()) {
                    message.append(Text.literal("\n视野内玩家 (" + players.size() + "):").formatted(Formatting.WHITE));
                    for (String line : players) {
                        message.append(Text.literal("\n  " + line).formatted(Formatting.DARK_GRAY));
                    }
                } else {
                    message.append(Text.literal("\n视野内无其他玩家").formatted(Formatting.DARK_GRAY));
                }
            }
        }

        AutoReconnect autoReconnect = Modules.get().get(AutoReconnect.class);
        if (autoReconnect != null && autoReconnect.isActive()) {
            message.append(Text.literal("\n\n信息 - 自动重连已禁用").formatted(Formatting.DARK_GRAY));
            autoReconnect.toggle();
        }

        if (mc.getNetworkHandler() != null) {
            mc.getNetworkHandler().sendChatMessage(message.getString());
            mc.getNetworkHandler().getConnection().disconnect(message);
        }
    }

    private List<String> getNearbyPlayersInfo() {
        List<String> out = new ArrayList<>();
        if (mc.world == null || mc.player == null) return out;

        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player.getUuid().equals(mc.player.getUuid())) continue;

            double distance = Math.sqrt(mc.player.squaredDistanceTo(player));
            String line = player.getName().getString()
                    + " (距离: " + String.format("%.1f", distance) + "格"
                    + ", 生命值: " + String.format("%.1f", player.getHealth())
                    + "/" + player.getMaxHealth() + ")";

            if (Friends.get().isFriend(player)) line += " [好友]";

            out.add(line);
        }

        return out;
    }

    private void enableHealthListener() {
        MeteorClient.EVENT_BUS.subscribe(staticListener);
    }

    private void disableHealthListener() {
        MeteorClient.EVENT_BUS.unsubscribe(staticListener);
    }

    private class StaticListener {
        @EventHandler
        private void healthListener(TickEvent.Post event) {
            if (isActive()) {
                disableHealthListener();
            } else if (mc.player != null && !mc.player.isDead() && mc.player.getHealth() > health.get()) {
                AutoLogModule.this.info("玩家生命值高于最低值，重新启用模块。");
                AutoLogModule.this.toggle();
                disableHealthListener();
            }
        }
    }
}
