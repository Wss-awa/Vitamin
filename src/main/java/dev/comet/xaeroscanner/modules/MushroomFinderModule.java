package dev.comet.xaeroscanner.modules;

import dev.comet.xaeroscanner.XaeroScannerAddon;
import dev.comet.xaeroscanner.mushroom.MushroomSearch;
import dev.comet.xaeroscanner.mushroom.MushroomVersion;
import dev.comet.xaeroscanner.utils.XaeroWaypoints;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;

/**
 * 移植自 Tanghulu 的 dev.tanghulu.addon.modules.MushroomFinder（显示名 "蘑菇岛定位"）。
 *
 * 用官方世界生成在指定半径内搜蘑菇岛，结果直接发到聊天栏。
 * 原版的 Xaero 航标保存没有移植（需要 Xaero 的 Waypoint API）。
 */
public class MushroomFinderModule extends Module {

    public enum SearchDetail {
        快速,
        均衡,
        精细;

        public int step() {
            return switch (this) {
                case 快速 -> 64;
                case 均衡 -> 32;
                case 精细 -> 8;
            };
        }
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    private final Setting<String> seedInput = sgGeneral.add(new StringSetting.Builder()
            .name("世界种子")
            .description("输入完整数字种子；留空则不搜索。定位需要正确种子。")
            .defaultValue("")
            .build());

    private final Setting<MushroomVersion> version = sgGeneral.add(new EnumSetting.Builder<MushroomVersion>()
            .name("世界生成版本")
            .description("目标区块实际生成时的版本。26.x 需要 Java 25。")
            .defaultValue(MushroomVersion.v1_21_11)
            .build());

    private final Setting<Integer> radius = sgGeneral.add(new IntSetting.Builder()
            .name("搜索半径")
            .description("主世界格数；从下界搜索时会先把玩家坐标乘以 8。")
            .defaultValue(16000)
            .min(64)
            .max(100000)
            .sliderRange(1000, 32000)
            .build());

    private final Setting<SearchDetail> detail = sgGeneral.add(new EnumSetting.Builder<SearchDetail>()
            .name("搜索精细度")
            .description("快速：每 64 格检查；均衡：32 格；精细：8 格。三种模式都会校验找到的位置。")
            .defaultValue(SearchDetail.均衡)
            .build());

    private final Setting<Boolean> saveToXaero = sgGeneral.add(new BoolSetting.Builder()
            .name("保存Xaero航点")
            .description("把找到的蘑菇岛写成 Xaero 航点（写在当前维度的航点集里）。")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> restart = sgGeneral.add(new BoolSetting.Builder()
            .name("重新搜索")
            .description("按当前种子、版本和位置重新搜索；关闭模块可取消。")
            .defaultValue(false)
            .onChanged(this::onRestartChanged)
            .build());

    private final Setting<Boolean> stop = sgGeneral.add(new BoolSetting.Builder()
            .name("停止搜索")
            .description("立即停止当前搜索，已找到的结果保留。")
            .defaultValue(false)
            .onChanged(this::onStopChanged)
            .build());

    private volatile long generation;
    private volatile MushroomSearch job;
    private Thread worker;

    public MushroomFinderModule() {
        super(XaeroScannerAddon.CATEGORY, "蘑菇岛定位", "按世界种子精准校验蘑菇岛位置。");
    }

    private void onRestartChanged(boolean value) {
        if (!value) return;

        mc.execute(() -> {
            restart.set(false);
            if (isActive()) start();
        });
    }

    private void onStopChanged(boolean value) {
        if (!value) return;

        mc.execute(() -> {
            stop.set(false);
            boolean running = worker != null;
            cancel();
            info(running ? "搜索已停止。" : "当前没有正在进行的搜索。");
        });
    }

    @Override
    public void onActivate() {
        start();
    }

    @Override
    public void onDeactivate() {
        if (worker != null) info("搜索已取消。");
        cancel();
    }

    private void cancel() {
        generation++;

        MushroomSearch current = job;
        if (current != null) current.close();

        if (worker != null) {
            worker.interrupt();
            worker = null;
        }

        job = null;
    }

    private void start() {
        cancel();

        long seed;
        try {
            seed = Long.parseLong(seedInput.get().trim());
        } catch (NumberFormatException e) {
            info("世界种子无效：请填写完整的数字种子。");
            return;
        }

        if (mc.player == null || mc.world == null) return;

        boolean inNether = mc.world.getRegistryKey() == World.NETHER;
        BlockPos pos = mc.player.getBlockPos();

        int searchX = inNether ? pos.getX() * 8 : pos.getX();
        int searchZ = inNether ? pos.getZ() * 8 : pos.getZ();

        long thisGeneration = ++generation;
        MushroomSearch search = new MushroomSearch();
        job = search;

        info("开始搜索蘑菇岛：种子 " + seed + "，中心 " + searchX + ", " + searchZ + "，半径 " + radius.get() + "。");

        worker = new Thread(() -> {
            try {
                List<MushroomSearch.Target> targets = search.runAll(
                        seed,
                        version.get(),
                        searchX,
                        searchZ,
                        radius.get(),
                        detail.get().step(),
                        status -> mc.execute(() -> {
                            if (thisGeneration == generation) info(status);
                        })
                );

                if (thisGeneration != generation) return;

                if (targets.isEmpty()) {
                    mc.execute(() -> info("半径内没有找到蘑菇岛。"));
                    return;
                }

                mc.execute(() -> {
                    info("找到 " + targets.size() + " 个蘑菇岛：");

                    boolean netherNow = mc.world != null && mc.world.getRegistryKey() == World.NETHER;
                    int index = 0;

                    for (MushroomSearch.Target target : targets) {
                        index++;
                        info("  主世界 (" + target.x() + ", " + target.z() + ")"
                                + "  下界 (" + target.netherX() + ", " + target.netherZ() + ")");

                        if (!saveToXaero.get()) continue;

                        try {
                            if (netherNow) {
                                XaeroWaypoints.add(target.netherX(), target.netherZ(),
                                        "蘑菇岛 #" + index + " 下界 [" + version.get() + "]",
                                        "蘑", 13, 64);
                            } else {
                                XaeroWaypoints.add(target.x(), target.z(),
                                        "蘑菇岛 #" + index + " [" + version.get() + "]",
                                        "蘑", 13, 64);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (InterruptedException ignored) {
                // 取消
            } catch (Exception e) {
                if (thisGeneration == generation) {
                    mc.execute(() -> info("搜索失败：" + e.getMessage()));
                }
            } finally {
                if (thisGeneration == generation) {
                    worker = null;
                    job = null;
                }
            }
        }, "vitamin-mushroom-search");

        worker.setDaemon(true);
        worker.start();
    }
}
