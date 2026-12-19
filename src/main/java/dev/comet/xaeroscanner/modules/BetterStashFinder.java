package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.scan.XaeroPlusSource;
import dev.comet.xaeroscanner.utils.Utils;
import dev.comet.xaeroscanner.utils.XaeroWaypoints;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.entity.player.PlayerMoveEvent;
import meteordevelopment.meteorclient.events.game.OpenScreenEvent;
import meteordevelopment.meteorclient.events.world.ChunkDataEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.WindowScreen;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.containers.WVerticalList;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WMinus;
import meteordevelopment.meteorclient.pathing.PathManagers;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StorageBlockListSetting;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.MeteorToast;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.CrafterBlockEntity;
import net.minecraft.block.entity.DispenserBlockEntity;
import net.minecraft.block.entity.EnderChestBlockEntity;
import net.minecraft.block.entity.FurnaceBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKey;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 移植自 jefff-mod 的 com.stash.hunt.modules.BetterStashFinder（显示名 "更好的藏匿点查找"）。
 *
 * 相对原版的改动：
 *  - 事件源从 XaeroPlus 的 EVENT_BUS + lambdaevents 换成 Meteor 自己的 {@link ChunkDataEvent}
 *  - 新旧区块判断仍走 XaeroPlus（反射），读不到就当作普通区块
 *  - Gson/Json 存档改为 CSV（原版本来也会写 CSV）
 *  - 去掉了「保存为 Xaero 路径点」（Meteor 的 Waypoint 没有公开构造函数）
 */
public class BetterStashFinder extends Module {

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgQQ = settings.createGroup("QQ通知");

    public List<Chunk> chunks = new ArrayList<>();

    private final Setting<List<BlockEntityType<?>>> storageBlocks = sgGeneral.add(new StorageBlockListSetting.Builder()
            .name("存储方块")
            .description("选择要查找的存储方块。")
            .defaultValue(StorageBlockListSetting.STORAGE_BLOCKS)
            .build());

    private final Setting<Integer> minimumStorageCount = sgGeneral.add(new IntSetting.Builder()
            .name("最少存储数")
            .description("区块内至少有多少存储方块才记录该区块。")
            .defaultValue(4)
            .min(1)
            .sliderMin(1)
            .build());

    private final Setting<Boolean> shulkerInstantHit = sgGeneral.add(new BoolSetting.Builder()
            .name("潜影盒即命中")
            .description("单个潜影盒是否算作藏匿点。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> crafterInstantHit = sgGeneral.add(new BoolSetting.Builder()
            .name("合成器即命中")
            .description("单个自动合成器是否算作藏匿点。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> disableOnTeleport = sgGeneral.add(new BoolSetting.Builder()
            .name("传送/死亡关闭")
            .description("开启后，重生或传送时自动关闭本模块，以防坐标泄露。")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> ignoreTrialChambers = sgGeneral.add(new BoolSetting.Builder()
            .name("忽略试炼密室")
            .description("尝试忽略试炼密室（容器下方是试炼刷怪笼或宝库）。")
            .defaultValue(true)
            .build());

    private final Setting<Integer> minimumDistance = sgGeneral.add(new IntSetting.Builder()
            .name("最小距离")
            .description("记录区块时距出生点的最小距离。")
            .defaultValue(0)
            .min(0)
            .sliderMax(10000)
            .build());

    private final Setting<Boolean> onlyOldchunks = sgGeneral.add(new BoolSetting.Builder()
            .name("仅老区块")
            .description("只统计已经加载过的区块。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> saveToXaero = sgGeneral.add(new BoolSetting.Builder()
            .name("保存Xaero航点")
            .description("把发现的藏匿点写成 Xaero 小地图/世界地图的航点。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> sendNotifications = sgGeneral.add(new BoolSetting.Builder()
            .name("通知")
            .description("发现新藏匿点时发送游戏内通知。")
            .defaultValue(true)
            .build());

    private final Setting<Mode> notificationMode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("通知方式")
            .description("通知方式。")
            .defaultValue(Mode.两者)
            .visible(sendNotifications::get)
            .build());

    private final Setting<Boolean> sendWebhook = sgGeneral.add(new BoolSetting.Builder()
            .name("发送Webhook")
            .description("找到藏匿点时发送 webhook。")
            .defaultValue(false)
            .build());

    public final Setting<String> webhookLink = sgGeneral.add(new StringSetting.Builder()
            .name("Webhook 地址")
            .description("Discord webhook 链接。")
            .defaultValue("")
            .visible(sendWebhook::get)
            .build());

    public final Setting<Boolean> advancedLogging = sgGeneral.add(new BoolSetting.Builder()
            .name("高级记录")
            .description("记录更多信息，包括每种容器的数量。")
            .defaultValue(false)
            .build());

    public final Setting<Boolean> ping = sgGeneral.add(new BoolSetting.Builder()
            .name("找到@提醒")
            .description("藏匿点/基地查找消息时 @你")
            .defaultValue(false)
            .visible(sendWebhook::get)
            .build());

    public final Setting<String> discordId = sgGeneral.add(new StringSetting.Builder()
            .name("Discord ID")
            .description("你的 Discord ID")
            .defaultValue("")
            .visible(() -> sendWebhook.get() && ping.get())
            .build());

    private final Setting<Boolean> sendQQ = sgQQ.add(new BoolSetting.Builder()
            .name("发送QQ")
            .description("发现新藏匿点时通过 OneBot v11 HTTP 接口（NapCat / LLOneBot 等）发送 QQ 消息。")
            .defaultValue(false)
            .build());

    public final Setting<String> qqApiUrl = sgQQ.add(new StringSetting.Builder()
            .name("OneBot API 地址")
            .description("OneBot v11 HTTP 服务地址，例如 http://127.0.0.1:3000 。")
            .defaultValue("http://127.0.0.1:3000")
            .visible(sendQQ::get)
            .build());

    public final Setting<String> qqToken = sgQQ.add(new StringSetting.Builder()
            .name("Access Token")
            .description("OneBot HTTP 服务的 access token（没有就留空）。")
            .defaultValue("")
            .visible(sendQQ::get)
            .build());

    public final Setting<QQTarget> qqTargetType = sgQQ.add(new EnumSetting.Builder<QQTarget>()
            .name("发送到")
            .description("发送到群聊或私聊。")
            .defaultValue(QQTarget.群聊)
            .visible(sendQQ::get)
            .build());

    public final Setting<String> qqTargetId = sgQQ.add(new StringSetting.Builder()
            .name("群号 / QQ号")
            .description("群聊填群号；私聊填 QQ 号（纯数字）。")
            .defaultValue("")
            .visible(sendQQ::get)
            .build());

    public final Setting<String> qqAtId = sgQQ.add(new StringSetting.Builder()
            .name("群聊@QQ号")
            .description("群聊时 @ 指定 QQ 号（可选，留空不 @）。")
            .defaultValue("")
            .visible(() -> sendQQ.get() && qqTargetType.get() == QQTarget.群聊)
            .build());

    private Vec3d lastPosition = null;

    public BetterStashFinder() {
        super(XaeroScannerAddon.CATEGORY, "更好的藏匿点查找",
                "Meteor 的藏匿点查找，但功能更多。");
    }

    @Override
    public void onActivate() {
        lastPosition = null;
        load();
    }

    @EventHandler
    private void onChunkData(ChunkDataEvent event) {
        if (mc.world == null) return;

        WorldChunk worldChunk = event.chunk();
        ChunkPos chunkPos = worldChunk.getPos();

        double chunkXAbs = Math.abs(chunkPos.x * 16.0);
        double chunkZAbs = Math.abs(chunkPos.z * 16.0);
        if (Math.sqrt(chunkXAbs * chunkXAbs + chunkZAbs * chunkZAbs) < minimumDistance.get()) return;

        Chunk chunk = new Chunk(chunkPos);

        RegistryKey<World> dimension = mc.world.getRegistryKey();
        boolean is119NewChunk = XaeroPlusSource.isNewChunk(chunkPos.x, chunkPos.z, dimension);
        boolean is112OldChunk = XaeroPlusSource.isOldChunk(chunkPos.x, chunkPos.z, dimension);

        if (onlyOldchunks.get() && is119NewChunk && !is112OldChunk) return;

        for (BlockEntity blockEntity : worldChunk.getBlockEntities().values()) {
            if (!storageBlocks.get().contains(blockEntity.getType())) continue;

            Block under = mc.world.getBlockState(blockEntity.getPos().down()).getBlock();
            if (ignoreTrialChambers.get() && (under == Blocks.TRIAL_SPAWNER || under == Blocks.VAULT)) continue;

            if (blockEntity instanceof ChestBlockEntity) chunk.chests++;
            else if (blockEntity instanceof BarrelBlockEntity) chunk.barrels++;
            else if (blockEntity instanceof ShulkerBoxBlockEntity) chunk.shulkers++;
            else if (blockEntity instanceof EnderChestBlockEntity) chunk.enderChests++;
            else if (blockEntity instanceof FurnaceBlockEntity) chunk.furnaces++;
            else if (blockEntity instanceof DispenserBlockEntity) chunk.dispensersDroppers++;
            else if (blockEntity instanceof HopperBlockEntity) chunk.hoppers++;
            else if (blockEntity instanceof CrafterBlockEntity) chunk.crafters++;
        }

        if (chunk.getTotal() < minimumStorageCount.get()
                && !(shulkerInstantHit.get() && chunk.shulkers > 0)
                && !(crafterInstantHit.get() && chunk.crafters > 0)) {
            return;
        }

        Chunk previous = null;
        int index = chunks.indexOf(chunk);
        if (index < 0) chunks.add(chunk);
        else previous = chunks.set(index, chunk);

        saveCsv();

        if (saveToXaero.get()) {
            try {
                XaeroWaypoints.add(chunk.x, chunk.z, waypointName(chunk), waypointColor(chunk));
            } catch (Throwable ignored) {
            }
        }

        if (!chunk.equals(previous) || !chunk.countsEqual(previous)) {
            notifyFound(chunk);

            if (sendWebhook.get() && !webhookLink.get().isEmpty()) {
                sendStashWebhook(chunk, is119NewChunk, is112OldChunk);
            }

            if (sendQQ.get() && !qqTargetId.get().isBlank()) {
                sendStashQQ(chunk, is119NewChunk, is112OldChunk);
            }
        }
    }

    private void notifyFound(Chunk chunk) {
        if (!sendNotifications.get()) return;

        switch (notificationMode.get()) {
            case 聊天 -> info("发现藏匿点 (highlight)%s(default), (highlight)%s(default)", chunk.x, chunk.z);
            case 提示 -> showToast();
            case 两者 -> {
                info("发现藏匿点 (highlight)%s(default), (highlight)%s(default)", chunk.x, chunk.z);
                showToast();
            }
        }
    }

    private void showToast() {
        MeteorToast toast = new MeteorToast.Builder(title)
                .icon(Items.CHEST)
                .text("发现藏匿点")
                .build();
        mc.getToastManager().add(toast);
    }

    private void sendStashWebhook(Chunk chunk, boolean isNew, boolean isOld) {
        String link = webhookLink.get();
        String pingId = ping.get() ? discordId.get() : null;
        String playerName = mc.getSession() == null ? "?" : mc.getSession().getUsername();

        if (!advancedLogging.get()) {
            String message = "Found stash at " + chunk.x + ", " + chunk.z + ".";
            new Thread(() -> Utils.sendWebhook(link, title, message, pingId, playerName)).start();
            return;
        }

        String chunkType;
        if (isNew && !isOld) chunkType = "new";
        else if (isNew) chunkType = "unfollowed 1.12";
        else if (!isOld) chunkType = "1.19";
        else chunkType = "followed 1.12";

        String json = "{\"embeds\": [{\"title\": \"Stash Found!\",\"color\": 2154012,\"description\": \"Coordinates: || X: "
                + chunk.x + " Z: " + chunk.z + "|| in " + chunkType + " chunks\",\"fields\": ["
                + field("Chests", chunk.chests) + ","
                + field("Barrels", chunk.barrels) + ","
                + field("Shulkers", chunk.shulkers) + ","
                + field("Ender Chests", chunk.enderChests) + ","
                + field("Hoppers", chunk.hoppers) + ","
                + field("Dispensers/Droppers", chunk.dispensersDroppers) + ","
                + field("Furnaces", chunk.furnaces) + ","
                + field("Crafters", chunk.crafters)
                + "]}]}";

        new Thread(() -> Utils.sendWebhook(link, json, pingId)).start();
    }

    /** 通过 OneBot v11 HTTP 接口发送 QQ 通知（NapCat / LLOneBot 等）。 */
    private void sendStashQQ(Chunk chunk, boolean isNew, boolean isOld) {
        String targetId = qqTargetId.get().trim();
        if (!targetId.matches("\\d+")) {
            System.out.println("[Vitamin] QQ 通知: 群号/QQ号必须是纯数字: " + targetId);
            return;
        }

        String apiBase = qqApiUrl.get().trim();
        if (apiBase.isEmpty()) return;

        boolean group = qqTargetType.get() == QQTarget.群聊;
        String atId = "";
        if (group && !qqAtId.get().isBlank()) {
            atId = qqAtId.get().trim();
            if (!atId.matches("\\d+")) {
                System.out.println("[Vitamin] QQ 通知: @QQ号必须是纯数字: " + atId);
                atId = "";
            }
        }

        String playerName = mc.getSession() == null ? "?" : mc.getSession().getUsername();
        String dimension = mc.world == null ? "?" : mc.world.getRegistryKey().getValue().toString();

        String chunkType;
        if (isNew && !isOld) chunkType = "新区块";
        else if (isNew) chunkType = "未跟随的 1.12 区块";
        else if (!isOld) chunkType = "1.19 区块";
        else chunkType = "已跟随的 1.12 区块";

        StringBuilder message = new StringBuilder();
        message.append("[Vitamin] 发现藏匿点！\n");
        message.append("坐标: ").append(chunk.x).append(", ").append(chunk.z).append('\n');
        message.append("维度: ").append(dimension).append('\n');
        message.append("容器总数: ").append(chunk.getTotal()).append('\n');

        if (advancedLogging.get()) {
            message.append("详情: 箱子 ").append(chunk.chests)
                    .append(" / 木桶 ").append(chunk.barrels)
                    .append(" / 潜影盒 ").append(chunk.shulkers)
                    .append(" / 末影箱 ").append(chunk.enderChests)
                    .append(" / 熔炉 ").append(chunk.furnaces)
                    .append(" / 发射器与投掷器 ").append(chunk.dispensersDroppers)
                    .append(" / 漏斗 ").append(chunk.hoppers)
                    .append(" / 合成器 ").append(chunk.crafters).append('\n');
        }

        message.append("区块类型: ").append(chunkType).append('\n');
        message.append("玩家: ").append(playerName);

        String text = message.toString();
        String finalAtId = atId;
        String token = qqToken.get();

        Thread thread = new Thread(() -> Utils.sendOneBotMessage(apiBase, token, group, targetId, finalAtId, text),
                "Vitamin-QQ-Notify");
        thread.setDaemon(true);
        thread.start();
    }

    private static String field(String name, int value) {
        return "{\"name\": \"" + name + "\",\"value\": " + value + ",\"inline\": true}";
    }

    /** 航点显示名：C:箱子数 B:木桶数 S:潜影盒 … */
    private static String waypointName(Chunk chunk) {
        StringBuilder sb = new StringBuilder();

        if (chunk.chests > 0) sb.append("C:").append(chunk.chests);
        if (chunk.barrels > 0) sb.append("B:").append(chunk.barrels);
        if (chunk.shulkers > 0) sb.append("S:").append(chunk.shulkers);
        if (chunk.enderChests > 0) sb.append("E:").append(chunk.enderChests);
        if (chunk.hoppers > 0) sb.append("H:").append(chunk.hoppers);
        if (chunk.dispensersDroppers > 0) sb.append("D:").append(chunk.dispensersDroppers);
        if (chunk.furnaces > 0) sb.append("F:").append(chunk.furnaces);
        if (chunk.crafters > 0) sb.append("A:").append(chunk.crafters);

        return sb.length() == 0 ? "Stash" : sb.toString();
    }

    /** 航点颜色：按容器总数分级。 */
    private static int waypointColor(Chunk chunk) {
        int total = chunk.getTotal();

        if (total < 15) return 10;
        if (total < 50) return 14;
        if (total < 100) return 12;
        return 4;
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        chunks.sort(Comparator.comparingInt(value -> -value.getTotal()));

        WVerticalList list = theme.verticalList();
        WButton clear = list.add(theme.button("清空")).widget();

        WTable table = theme.table();
        if (!chunks.isEmpty()) list.add(table);

        clear.action = () -> {
            for (Chunk chunk : chunks) {
                try {
                    XaeroWaypoints.remove(chunk.x, chunk.z);
                } catch (Throwable ignored) {
                }
            }

            chunks.clear();
            table.clear();
            saveCsv();
        };

        fillTable(theme, table);
        return list;
    }

    private void fillTable(GuiTheme theme, WTable table) {
        for (Chunk chunk : new ArrayList<>(chunks)) {
            table.add(theme.label("坐标: " + chunk.x + ", " + chunk.z));
            table.add(theme.label("总数: " + chunk.getTotal()));

            WButton open = table.add(theme.button("详情")).widget();
            open.action = () -> mc.setScreen(new ChunkScreen(theme, chunk));

            WButton gotoBtn = table.add(theme.button("前往")).widget();
            gotoBtn.action = () -> PathManagers.get().moveTo(new BlockPos(chunk.x, 0, chunk.z), true);

            WMinus delete = table.add(theme.minus()).widget();
            delete.action = () -> {
                if (chunks.remove(chunk)) {
                    try {
                        XaeroWaypoints.remove(chunk.x, chunk.z);
                    } catch (Throwable ignored) {
                    }

                    table.clear();
                    fillTable(theme, table);
                    saveCsv();
                }
            };

            table.row();
        }
    }

    private File getCsvFile() {
        String world = meteordevelopment.meteorclient.utils.Utils.getFileWorldName();
        return new File(new File(new File(MeteorClient.FOLDER, "更好的藏匿点查找"), world), "stashes.csv");
    }

    private void load() {
        File file = getCsvFile();
        if (!file.exists()) return;

        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            reader.readLine(); // header

            String line;
            while ((line = reader.readLine()) != null) {
                String[] values = line.split(",");
                if (values.length < 10) continue;

                // 前两列是区块坐标（不是方块坐标）
                Chunk chunk = new Chunk(new ChunkPos(Integer.parseInt(values[0].trim()),
                        Integer.parseInt(values[1].trim())));
                chunk.chests = Integer.parseInt(values[2].trim());
                chunk.barrels = Integer.parseInt(values[3].trim());
                chunk.shulkers = Integer.parseInt(values[4].trim());
                chunk.enderChests = Integer.parseInt(values[5].trim());
                chunk.furnaces = Integer.parseInt(values[6].trim());
                chunk.dispensersDroppers = Integer.parseInt(values[7].trim());
                chunk.hoppers = Integer.parseInt(values[8].trim());
                chunk.crafters = Integer.parseInt(values[9].trim());
                chunk.calculatePos();

                chunks.add(chunk);
            }
        } catch (Exception ignored) {
        }
    }

    private void saveCsv() {
        try {
            File file = getCsvFile();
            file.getParentFile().mkdirs();

            try (Writer writer = new FileWriter(file)) {
                writer.write("ChunkX,ChunkZ,Chests,Barrels,Shulkers,EnderChests,Furnaces,DispensersDroppers,Hoppers,Crafters\n");
                for (Chunk chunk : chunks) chunk.write(writer);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public String getInfoString() {
        return String.valueOf(chunks.size());
    }

    @EventHandler
    private void onOpenScreenEvent(OpenScreenEvent event) {
        if (event.screen instanceof DeathScreen && disableOnTeleport.get()) toggle();
    }

    @EventHandler
    private void onPlayerMove(PlayerMoveEvent event) {
        if (mc.player == null) return;

        Vec3d pos = new Vec3d(mc.player.getX(), mc.player.getY(), mc.player.getZ());

        if (lastPosition != null && disableOnTeleport.get() && pos.squaredDistanceTo(lastPosition) > 256.0) {
            toggle();
        }

        lastPosition = pos;
    }

    public static class Chunk {
        private static final StringBuilder SB = new StringBuilder();

        public final ChunkPos chunkPos;
        public transient int x;
        public transient int z;

        public int chests;
        public int barrels;
        public int shulkers;
        public int enderChests;
        public int furnaces;
        public int dispensersDroppers;
        public int hoppers;
        public int crafters;

        public Chunk(ChunkPos chunkPos) {
            this.chunkPos = chunkPos;
            calculatePos();
        }

        public void calculatePos() {
            x = chunkPos.x * 16 + 8;
            z = chunkPos.z * 16 + 8;
        }

        public int getTotal() {
            return chests + barrels + shulkers + enderChests + furnaces + dispensersDroppers + hoppers + crafters;
        }

        public void write(Writer writer) throws Exception {
            SB.setLength(0);
            SB.append(chunkPos.x).append(',').append(chunkPos.z).append(',');
            SB.append(chests).append(',')
                    .append(barrels).append(',')
                    .append(shulkers).append(',')
                    .append(enderChests).append(',')
                    .append(furnaces).append(',')
                    .append(dispensersDroppers).append(',')
                    .append(hoppers).append(',')
                    .append(crafters)
                    .append('\n');
            writer.write(SB.toString());
        }

        public boolean countsEqual(Chunk c) {
            return c != null && (chests != c.chests
                    || barrels != c.barrels
                    || shulkers != c.shulkers
                    || enderChests != c.enderChests
                    || furnaces != c.furnaces
                    || dispensersDroppers != c.dispensersDroppers
                    || hoppers != c.hoppers
                    || crafters != c.crafters);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            return Objects.equals(chunkPos, ((Chunk) o).chunkPos);
        }

        @Override
        public int hashCode() {
            return Objects.hash(chunkPos);
        }
    }

    private static class ChunkScreen extends WindowScreen {
        private final Chunk chunk;

        public ChunkScreen(GuiTheme theme, Chunk chunk) {
            super(theme, "区块 " + chunk.x + ", " + chunk.z);
            this.chunk = chunk;
        }

        @Override
        public void initWidgets() {
            WTable table = add(theme.table()).expandX().widget();

            row(table, "总数:", chunk.getTotal());
            table.add(theme.horizontalSeparator()).expandX();
            table.row();
            row(table, "箱子:", chunk.chests);
            row(table, "木桶:", chunk.barrels);
            row(table, "潜影盒:", chunk.shulkers);
            row(table, "末影箱:", chunk.enderChests);
            row(table, "熔炉:", chunk.furnaces);
            row(table, "发射器/投掷器:", chunk.dispensersDroppers);
            row(table, "漏斗:", chunk.hoppers);
            row(table, "合成器:", chunk.crafters);
        }

        private void row(WTable table, String label, int value) {
            table.add(theme.label(label));
            table.add(theme.label(String.valueOf(value)));
            table.row();
        }
    }

    public enum Mode {
        聊天,
        提示,
        两者;

        @Override
        public String toString() {
            return switch (this) {
                case 聊天 -> "聊天栏";
                case 提示 -> "Toast";
                case 两者 -> "两者";
            };
        }
    }

    public enum QQTarget {
        群聊,
        私聊
    }
}
