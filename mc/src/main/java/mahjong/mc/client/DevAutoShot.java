package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.GameState;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.registry.ModBlocks;

/**
 * 开发用：自动摆一张牌桌、把镜头放到东家位置、截图、退出。
 *
 * <p><b>只有 run/.shot 文件存在时才生效</b>，正常游玩不会触发。
 * 用来在没有交互的情况下验证"牌在游戏里长什么样"：</p>
 *
 * <pre>
 *   echo. &gt; run\.shot
 *   gradlew runClient --args="--quickPlaySingleplayer shotworld"
 * </pre>
 *
 * <p>摆的场景在 (0, 100)：13×13 石台 + 5×5 牌桌，玩家站在东家位置（离桌心 3.473、俯角 31.6°）。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DevAutoShot {

    private static final Path FLAG = Path.of(".shot");
    /** 额外开关：run/.sit 存在时，开发钩子会替玩家入座一次（验证 B1.4 的托管流程）。 */
    private static final Path SIT_FLAG = Path.of(".sit");
    /** run/.idle：入座后什么都不做，验证 B1.6 的出牌超时（15 秒判离桌 + 退钱）。 */
    private static final Path IDLE_FLAG = Path.of(".idle");
    /** run/.map：D2 平面图截图（配合 .shot）。 */
    private static final Path MAP_FLAG = Path.of(".map");
    private static int tick = -1;
    /** 入座之后等发牌放完再替你出一张牌（验证 B1.5 的命令链）。 */
    private static int discardAt = -1;
    /** 看到 SETTLING（一局结束）的那一刻；-1 = 还没等到。 */
    private static int endShot = -1;
    /** D4 结算面板拍过没有（点确认就关，只能抢一张）。 */
    private static boolean settlementShot;
    /** 面板刚 set 上时这一帧还没画出来，隔几拍再截。 */
    private static int settlementShotAt = -1;

    private DevAutoShot() {
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        if (tick < 0) {
            if (!Files.exists(FLAG)) {
                return;
            }
            MahjongMod.LOG.info("[mahjong] dev auto-shot armed");
            // 无人值守：窗口失焦时单机世界会被暂停（integrated server 停 tick），
            // 自动验收就永远等不到开局 —— 所以开发钩子打开时强制关掉。
            mc.options.pauseOnLostFocus = false;
            tick = 0;
        }
        tick++;

        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }

        if (tick == 40) {
            buildScene(server);
        } else if (tick == 60 && (Files.exists(SIT_FLAG) || Files.exists(IDLE_FLAG))) {
            // 开发钩子：给玩家一个装了 100 钻的钱包，然后"右键"桌子入座一次
            devSit(server);
            if (Files.exists(SIT_FLAG)) {
                discardAt = 600;
            }
        } else if (tick == 600 && Files.exists(IDLE_FLAG)) {
            devIdleCheck(server);
        } else if (discardAt > 0 && tick >= discardAt) {
            discardAt = -1;
            devDiscard(server);
        } else if (tick == 100) {
            mc.options.hideGui = true;
        } else if (tick == 115) {
            // 发牌动画中间帧（骰子 45 tick + 发牌 61 tick，约 85~146）
            shot(mc, "deal");
            MahjongMod.LOG.info("[mahjong] shot(deal) at dealTicks={}", TableBlockEntity.lastDealTicks);
        } else if (tick == 200) {
            // 牌局刚走了几步
            shot(mc, "seat");
        } else if (tick == 780 && Files.exists(MAP_FLAG)) {
            // D2：平面图截图（需要 .shot + .map）。等牌局真打起来再拍，否则全是牌背。
            mc.setScreen(new TableMapScreen(new BlockPos(-2, 100, -2)));
        } else if (tick == 792 && Files.exists(MAP_FLAG)) {
            shot(mc, "map");
            mc.setScreen(null);
        } else if (tick == 330) {
            // 同一机位，十几秒之后 —— 牌河应该明显长了
            shot(mc, "seat-later");
        } else if (tick > 330) {
            // D4：结算面板一出现就排一张 —— 它比"一局结束"晚几拍，而且点一下确认就关。
            // 屏幕 set 上之后的这一帧还没画 GUI，所以隔 3 tick 再截。
            if (endShot >= 0 && !settlementShot && mc.screen instanceof TableSettlementScreen) {
                settlementShot = true;
                settlementShotAt = tick + 3;
            }
            if (settlementShotAt > 0 && tick >= settlementShotAt) {
                settlementShotAt = -1;
                shot(mc, "settlement");
            }
            // B1.1：牌局在服务端，客户端只能从公开视图里看到阶段。
            // 等它变成 SETTLING（一局结束）再拍，别撞上下一局的发牌动画。
            if (endShot < 0) {
                var view = TableBlockEntity.view(new BlockPos(-2, 100, -2));
                if (view != null && view.phase() == GameState.Phase.ENDED) {
                    endShot = tick;
                    MahjongMod.LOG.info("[mahjong] 拍到一局结束：第 {} 局，庄家 {}", view.handNumber(), view.dealer());
                } else if (tick > 1600) {
                    MahjongMod.LOG.info("[mahjong] 等不到本局结束，直接停（tick {}）", tick);
                    finish(mc, "等不到本局结束");
                }
            } else if (tick == endShot + 20) {
                shot(mc, "hand-over");
            } else if (tick == endShot + 60) {
                MahjongMod.LOG.info("[mahjong] dev auto-shot done, stopping");
                finish(mc, "一局打完");
            }
        }
    }

    /**
     * 收尾：如果这次是"自动点击"验收（{@code .click}），写一份报告再退出。
     *
     * <p>判据只有两条：<b>真的点到了按钮</b>（≥ 5 次），以及<b>这一局真的打完了</b>。
     * 光看到界面弹出不算 —— 那可能只是画出来了、点下去没反应。</p>
     */
    private static void finish(Minecraft mc, String why) {
        if (!Files.exists(Path.of(".click"))) {
            mc.stop();
            return;
        }
        int clicks = ClientEvents.devClicks();
        boolean ok = clicks >= 5 && endShot >= 0;
        String text = "mahjong 客户端自动验收（.click）\n\n"
                + "为什么停：" + why + "\n"
                + "输入层点击次数：" + clicks + "\n"
                + "看到一局结束：" + (endShot >= 0) + "\n"
                + "RESULT: " + (ok ? "PASS" : "FAIL") + "\n";
        try {
            Files.writeString(Path.of("autotest-client-report.txt"),
                    text, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException ex) {
            MahjongMod.LOG.warn("[mahjong] 写客户端报告失败：{}", ex.toString());
        }
        MahjongMod.LOG.info("[mahjong] 客户端自动验收 RESULT: {}（点击 {} 次，看到结束={}）",
                ok ? "PASS" : "FAIL", clicks, endShot >= 0);
        mc.stop();
    }

    /** 挂机检查：15 秒没出牌，应该已经被判离桌、托管退回。 */
    private static void devIdleCheck(MinecraftServer server) {
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        mahjong.game.Table table = mahjong.mc.server.ServerTables.seatedTable(player);
        int wallet = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack s = player.getInventory().getItem(i);
            if (s.getItem() == mahjong.mc.registry.ModItems.WALLET.get()) {
                wallet += mahjong.mc.item.WalletItem.diamonds(s);
            }
        }
        MahjongMod.LOG.info("[mahjong] idle 检查：还坐在桌上={} 钱包={} 钻 桌子阶段={}",
                table != null, wallet, table == null ? "-" : table.phase());
    }

    /** 入座之后用真实命令打一张，验证 /mahjong 的整条链（B1.5）。 */
    private static void devDiscard(MinecraftServer server) {
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        mahjong.game.Table table = mahjong.mc.server.ServerTables.seatedTable(player);
        if (table == null || table.game() == null) {
            MahjongMod.LOG.info("[mahjong] dev discard：没有桌子");
            return;
        }
        mahjong.core.Seat seat = table.seatOf(player.getId());
        if (table.game().actor() != seat) {
            MahjongMod.LOG.info("[mahjong] dev discard：还没轮到我（actor={}）", table.game().actor());
            return;
        }
        int kind = -1;
        for (int k = 0; k < mahjong.core.Tile.KIND_COUNT; k++) {
            if (table.game().hand(seat).count(k) > 0) {
                kind = k;
                break;
            }
        }
        if (kind < 0) {
            return;
        }
        int before = table.game().actions().size();
        int result = server.getCommands().performPrefixedCommand(player.createCommandSourceStack(),
                "mahjong d " + mahjong.mc.command.MahjongCommand.name(kind));
        MahjongMod.LOG.info("[mahjong] dev discard：{} -> 命令返回 {}，动作 {} -> {}，现在该 {}",
                mahjong.mc.command.MahjongCommand.name(kind), result, before,
                table.game().actions().size(), table.game().actor());
    }

    /** 旁路测试 B1.4：发钱包 → 模拟右键 → 打印座位与托管结果。 */
    private static void devSit(MinecraftServer server) {
        ServerLevel level = server.overworld();
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        BlockPos master = new BlockPos(-2, 100, -2);

        net.minecraft.world.item.ItemStack wallet = null;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack s = player.getInventory().getItem(i);
            if (s.getItem() == mahjong.mc.registry.ModItems.WALLET.get()) {
                wallet = s;
                break;
            }
        }
        if (wallet == null) {
            wallet = new net.minecraft.world.item.ItemStack(mahjong.mc.registry.ModItems.WALLET.get());
            player.getInventory().add(wallet);
        }
        int overflow = mahjong.mc.item.WalletItem.fill(wallet, 100);
        player.getInventory().selected = 0;

        BlockState state = level.getBlockState(master);
        net.minecraft.world.phys.BlockHitResult hit = new net.minecraft.world.phys.BlockHitResult(
                net.minecraft.world.phys.Vec3.atCenterOf(master),
                net.minecraft.core.Direction.UP, master, false);
        net.minecraft.world.InteractionResult result = state.use(level, player,
                net.minecraft.world.InteractionHand.MAIN_HAND, hit);

        mahjong.game.Table table = mahjong.mc.server.ServerTables.seatedTable(player);
        String seat = table == null ? "-" : String.valueOf(table.seatOf(player.getId()));
        int escrow = table == null || table.seatOf(player.getId()) == null
                ? -1 : table.player(table.seatOf(player.getId())).wallet;
        MahjongMod.LOG.info("[mahjong] dev sit：result={} 钱包溢出={} 座位={} 托管={} 钱包剩={}",
                result, overflow, seat, escrow,
                mahjong.mc.item.WalletItem.diamonds(player.getInventory().getItem(0)));
    }

    private static void spectator(MinecraftServer server, double x, double y, double z,
                                  float yaw, float pitch) {
        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        p.setGameMode(GameType.SPECTATOR);
        p.teleportTo(server.overworld(), x, y, z, yaw, pitch);
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, "mahjong-" + name + ".png", mc.getMainRenderTarget(),
                c -> MahjongMod.LOG.info("[mahjong] screenshot {}: {}", name, c.getString()));
    }

    private static void moveCamera(MinecraftServer server, double x, double y, double z,
                                   float yaw, float pitch) {
        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        p.teleportTo(server.overworld(), x, y, z, yaw, pitch);
    }

    private static void buildScene(MinecraftServer server) {
        ServerLevel level = server.overworld();
        int oy = 100;

        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                level.setBlockAndUpdate(new BlockPos(x, oy - 1, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlockAndUpdate(new BlockPos(x, oy + dy, z),
                            Blocks.AIR.defaultBlockState());
                }
            }
        }
        // 俯视机位站的小柱子
        for (int dy = 0; dy <= 1; dy++) {
            level.setBlockAndUpdate(new BlockPos(4, oy + dy, 4),
                    Blocks.SMOOTH_STONE.defaultBlockState());
        }

        // 桌子 25 块：主块在 (-2, oy, -2)，所以桌心在 (0.5, oy, 0.5)
        for (int dx = 0; dx < 5; dx++) {
            for (int dz = 0; dz < 5; dz++) {
                level.setBlockAndUpdate(new BlockPos(-2 + dx, oy, -2 + dz),
                        ModBlocks.TABLE.get().defaultBlockState()
                                .setValue(TableBlock.PART, dx + 5 * dz));
            }
        }

        level.setDayTime(6000);
        level.setWeatherParameters(6000, 0, false, false);

        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        p.teleportTo(level, 0.5 + 3.473, oy, 0.5, 90f, 17f);
        MahjongMod.LOG.info("[mahjong] dev scene built, player at {}", p.position());
    }
}
