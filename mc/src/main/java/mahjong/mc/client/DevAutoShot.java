package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.item.WalletItem;
import mahjong.mc.net.ClientSeatStates;
import mahjong.mc.net.ClientboundSeatState;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.registry.ModItems;
import mahjong.mc.server.ServerTables;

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
    /** run/.idle：入座后什么都不做，验证 B1.6 的出牌超时（40 秒判离桌 + 退钱）。 */
    private static final Path IDLE_FLAG = Path.of(".idle");
    /** run/.map：D2 平面图截图（配合 .shot）。 */
    private static final Path MAP_FLAG = Path.of(".map");
    /** run/.arm-hover：强制悬停第几张手牌，输入层一弹出就拍一张 P2.3 截图。 */
    private static final Path ARM_HOVER_FLAG = Path.of(".arm-hover");
    /** V4：出牌超时（40 秒）→ 判离桌 → 退款。 */
    private static final Path VTEST_AFK = Path.of(".vtest-afk");
    /** V3：演示局打到一半再坐 → 排队 → 局末入座 → 下一局打起来。 */
    private static final Path VTEST_LATE = Path.of(".vtest-late");
    /** V2：断线重连（**需要专用服务器**，单机退出会重启服务器，走的是 E1）。 */
    private static final Path VTEST_RECONNECT = Path.of(".vtest-reconnect");
    /** V2 的重连地址：和 autotest-v.bat 里的服务端端口一致。 */
    private static final String RECONNECT_ADDR = "127.0.0.1:25565";
    /** V 组的报告（和客户端自动验收的报告分开）。 */
    private static final Path VREPORT = Path.of("vtest-report.txt");
    private static int tick = -1;
    /** "" = 不是 V 测试；"afk" / "late" / "reconnect"。 */
    private static String vtest = "";
    /** late 场景：什么时候坐下的（排队起点）。 */
    private static int vtestSatAt = -1;
    private static boolean vtestSat;
    /** P2.3：悬停截图只拍一次；{@code hoverAt} 让手先走完平滑再拍。 */
    private static boolean hoverShot;
    private static int hoverAt = -1;
    /** P2.4b：和牌推倒的中间帧（结算面板延迟 1.5s，正好拍得到）。 */
    private static boolean pushShot;
    /** reconnect 场景的状态机。 */
    private static int reconnectPhase;
    private static int reconnectAt;
    private static int disconnectedAt = -1;
    private static int handBefore;
    private static String seatBefore = "?";
    /** 报告只写一次（mc.stop() 之后还会再跑几拍）。 */
    private static boolean vtestDone;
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
        if (tick < 0) {
            if (!Files.exists(FLAG)) {
                return;
            }
            MahjongMod.LOG.info("[mahjong] dev auto-shot armed");
            // 无人值守：窗口失焦时单机世界会被暂停（integrated server 停 tick），
            // 自动验收就永远等不到开局 —— 所以开发钩子打开时强制关掉。
            mc.options.pauseOnLostFocus = false;
            // V 组：一次只跑一个场景（flag 文件的名字就是场景名）
            vtest = Files.exists(VTEST_AFK) ? "afk"
                    : Files.exists(VTEST_LATE) ? "late"
                    : Files.exists(VTEST_RECONNECT) ? "reconnect" : "";
            if (!vtest.isEmpty()) {
                MahjongMod.LOG.info("[mahjong] V 测试场景：{}", vtest);
            }
            tick = 0;
        }
        tick++;
        // V2 断线重连在**专用服务器**上跑：断线期间 level/player 都是 null，
        // 所以它必须放在下面的 null 检查之前。
        if ("reconnect".equals(vtest)) {
            stepReconnect(mc);
            return;
        }
        if (mc.level == null || mc.player == null) {
            return;
        }

        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }

        if (tick == 40) {
            buildScene(server);
        } else if (tick == 45 && "late".equals(vtest)) {
            // 场景是 setBlock 搭的，走不到 setPlacedBy，所以手动开一局演示（4 个 AI）。
            // 等它 RUNNING 之后再坐 —— 那条路才是"局中右键 = 排队"。
            Table at = ServerTables.table(server.overworld(), new BlockPos(-2, 100, -2));
            if (at != null) {
                at.enableDemo();
                MahjongMod.LOG.info("[mahjong] V-late：先开演示局，等人局中坐进去");
            }
        } else if (tick == 60 && (Files.exists(SIT_FLAG) || Files.exists(IDLE_FLAG)
                || "afk".equals(vtest))) {
            // 开发钩子：给玩家一个装了 100 钻的钱包，然后"右键"桌子入座一次
            devSit(server);
            if (Files.exists(SIT_FLAG)) {
                discardAt = 600;
            }
        } else if (tick == 60 && "late".equals(vtest)) {
            // 故意先不坐：等演示局打起来再坐，走的才是"局中右键 = 排队"
        } else if ("late".equals(vtest) && !vtestSat && tick >= 80 && tick % 10 == 0) {
            Table at = ServerTables.table(server.overworld(), new BlockPos(-2, 100, -2));
            if (at != null && at.phase() == Table.Phase.RUNNING) {
                devSit(server);
                vtestSat = true;
                vtestSatAt = tick;
                MahjongMod.LOG.info("[mahjong] V-late：演示局打到一半，现在入座（应被判为排队）");
            }
        } else if ("late".equals(vtest) && vtestSat && tick >= vtestSatAt + 100 && tick % 20 == 0) {
            vtestLate(server);
        } else if ("afk".equals(vtest) && tick == 1300) {
            vtestAfk(server);
        } else if (tick == 1000 && Files.exists(IDLE_FLAG)) {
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
        } else if (tick == 190) {
            // 手臂：先把镜头压低到 35°（正常低头看手牌的角度），200 拍完再抬回 17°
            mc.player.setXRot(35f);
        } else if (tick == 200) {
            shot(mc, "arm");
        } else if (tick == 205) {
            mc.player.setXRot(17f);
        } else if (tick == 215) {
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
        } else if (!hoverShot && tick > 500 && Files.exists(ARM_HOVER_FLAG)
                && mc.screen instanceof TableInputScreen) {
            // P2.3：输入层弹出来了；等 10 tick 让手臂平滑到位再拍
            if (hoverAt < 0) {
                hoverAt = tick + 10;
            } else if (tick >= hoverAt) {
                hoverShot = true;
                shot(mc, "hover");
                MahjongMod.LOG.info("[mahjong] shot(hover) at tick {}", tick);
            }
        } else if (tick > 330 && vtest.isEmpty()) {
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
            } else if (tick == endShot + 8 && !pushShot) {
                // P2.4b：赢家整手正在立→平（约 0.74s），结算面板被 ClientEvents 延迟 1.5s
                pushShot = true;
                shot(mc, "push");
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

    /** 挂机检查：40 秒没出牌，应该已经被判离桌、托管退回。 */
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

    // ------------------------------------------------------------------
    // V 组：真客户端上的超时 / 迟到（一次一个场景，报告写 vtest-report.txt）
    // ------------------------------------------------------------------

    /**
     * V2：真断线重连（专用服务器）。
     *
     * <p>流程：坐下 → {@code /mahjong vkick}（服务端真踢）→ 客户端看到连接丢失 →
     * 3 秒后 {@link ConnectScreen#startConnecting} 重连 → 回到原座位。</p>
     *
     * <p><b>为什么必须专用服务器</b>：单机"退出/丢连接"会把 integrated server 一起停掉，
     * 重连走的是 E1 存档恢复，验不到"60 秒宽限 + 回原座位"这条规则。</p>
     */
    private static void stepReconnect(Minecraft mc) {
        switch (reconnectPhase) {
            case 0 -> {
                BlockPos table = ClientSeatStates.latest();
                ClientboundSeatState st = table == null ? null : ClientSeatStates.get(table);
                // 要等**牌局真的在打**再踢：卡在筹备期（第 0 局）踢，验的只是"座位还在"，
                // 验不到 V2 真正的那句"牌局还在"。
                if (st != null && ClientSeatStates.fresh(table, 2000)
                        && st.tablePhase == Table.Phase.RUNNING) {
                    handBefore = st.handNumber;
                    seatBefore = Seat.of(st.seat).label();
                    reconnectAt = tick + 100;
                    reconnectPhase = 1;
                    MahjongMod.LOG.info("[mahjong] V-reconnect：已坐下（{} 座，第 {} 局在打），5 秒后请求踢线",
                            seatBefore, handBefore);
                } else if (tick > 2400) {
                    writeVReport(mc, "reconnect", false, "2400 tick 还没进牌局（服务端要 .autoplay-dev）");
                }
            }
            case 1 -> {
                if (tick >= reconnectAt) {
                    if (mc.getConnection() == null) {
                        writeVReport(mc, "reconnect", false, "还没坐下就被断开");
                        return;
                    }
                    MahjongMod.LOG.info("[mahjong] V-reconnect：/mahjong vkick");
                    mc.getConnection().sendCommand("mahjong vkick");
                    reconnectAt = tick + 200;
                    reconnectPhase = 2;
                }
            }
            case 2 -> {
                boolean gone = mc.level == null && mc.getConnection() == null;
                if (!gone) {
                    if (tick > reconnectAt) {
                        writeVReport(mc, "reconnect", false, "踢了 10 秒客户端还没断开");
                    }
                    return;
                }
                if (disconnectedAt < 0) {
                    disconnectedAt = tick;
                    MahjongMod.LOG.info("[mahjong] V-reconnect：客户端已断开，3 秒后重连");
                }
                if (tick - disconnectedAt >= 60) {
                    MahjongMod.LOG.info("[mahjong] V-reconnect：重连 {}", RECONNECT_ADDR);
                    ServerAddress address = ServerAddress.parseString(RECONNECT_ADDR);
                    ServerData data = new ServerData("mahjong-v2", RECONNECT_ADDR, false);
                    ConnectScreen.startConnecting(new TitleScreen(), mc, address, data, false);
                    reconnectAt = tick + 1200;
                    reconnectPhase = 3;
                }
            }
            case 3 -> {
                BlockPos table = ClientSeatStates.latest();
                ClientboundSeatState st = table == null ? null : ClientSeatStates.get(table);
                if (st != null && ClientSeatStates.fresh(table, 2000)) {
                    int waited = Math.max(0, tick - (disconnectedAt < 0 ? tick : disconnectedAt));
                    boolean sameSeat = Seat.of(st.seat).label().equals(seatBefore);
                    boolean stillPlaying = st.tablePhase == Table.Phase.RUNNING
                            && st.handNumber >= handBefore;
                    writeVReport(mc, "reconnect", sameSeat && stillPlaying,
                            "断线 " + (waited / 20) + " 秒后重连：回到 " + Seat.of(st.seat).label()
                                    + " 座，第 " + st.handNumber + " 局（阶段 " + st.tablePhase + "）；"
                                    + "断线前 " + seatBefore + " 座 / 第 " + handBefore + " 局");
                } else if (tick > reconnectAt) {
                    writeVReport(mc, "reconnect", false, "重连后 60 秒还没回到座位");
                }
            }
            default -> {
            }
        }
    }

    /**
     * V4：坐下之后**什么都不做** → 40 秒出牌超时 → 判离桌 → 托管退回。
     *
     * <p>这是一条只有真客户端才能走的链：超时判定的输入是"人没动作"，
     * 服务端自动验收里的假座位没有连接，只能验驱动层、验不到"客户端不动"。</p>
     */
    private static void vtestAfk(MinecraftServer server) {
        Minecraft mc = Minecraft.getInstance();
        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        Table seated = ServerTables.seatedTable(p);
        Table table = ServerTables.table(server.overworld(), new BlockPos(-2, 100, -2));
        int wallet = walletDiamonds(p);
        boolean kicked = seated == null;
        boolean refunded = wallet > 0;
        boolean closed = table != null && table.phase() == Table.Phase.CLOSED;
        boolean started = table != null && table.handNumber() >= 1;
        boolean ok = kicked && refunded && closed && started;
        writeVReport(mc, "afk", ok, "坐下=" + (seated != null) + "；钱包=" + wallet
                + "；桌子阶段=" + (table == null ? "-" : table.phase())
                + "；局号=" + (table == null ? -1 : table.handNumber())
                + "；期望：被踢 / 钱回钱包 / 桌子关闭 / 至少开过一局");
    }

    /**
     * V3：演示局打到一半再坐下 → 走"局中右键 = 排队" → 局末自动入座 → 下一局真的打起来。
     *
     * <p>"迟到玩家"在单人环境里只能这样造：先让演示局（4 个 AI）跑起来，人再坐进去。
     * 真正验的是排队那条队列：{@code sit()} 在 RUNNING 时只入队、不扣钱、不占座。</p>
     */
    private static void vtestLate(MinecraftServer server) {
        Minecraft mc = Minecraft.getInstance();
        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        Table seated = ServerTables.seatedTable(p);
        // 注意：上桌那一刻 endDemo 会把局号复位成 0，而旧的演示局 game 还挂着（ENDED）。
        // 所以不能只看 "game != null" —— 要等到**新的一局**真的开起来（局号 >= 1 且 game 没结束）。
        if (seated != null && seated.handNumber() >= 1 && seated.game() != null
                && seated.game().phase() != GameState.Phase.ENDED) {
            writeVReport(mc, "late", true, "排队 " + (tick - vtestSatAt) + " tick 后上桌，第 "
                    + seated.handNumber() + " 局在打（座位 " + seated.seatOf(p.getUUID()) + "）");
            return;
        }
        if (tick > 3600) {
            writeVReport(mc, "late", false, "到 3600 tick 还没上桌：坐下=" + (seated != null)
                    + "，局号=" + (seated == null ? -1 : seated.handNumber()));
        }
    }

    /** 包里所有钱包的钻石总数（退款到账的判据）。 */
    private static int walletDiamonds(ServerPlayer p) {
        int n = 0;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            var s = p.getInventory().getItem(i);
            if (s.getItem() == ModItems.WALLET.get()) {
                n += WalletItem.diamonds(s);
            }
        }
        return n;
    }

    private static void writeVReport(Minecraft mc, String scenario, boolean ok, String detail) {
        if (vtestDone) {
            return;
        }
        vtestDone = true;
        String text = "mahjong V 测试（" + scenario + "）\n\n"
                + detail + "\n"
                + "RESULT: " + (ok ? "PASS" : "FAIL") + "\n";
        try {
            Files.writeString(VREPORT, text, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException ex) {
            MahjongMod.LOG.warn("[mahjong] 写 V 报告失败：{}", ex.toString());
        }
        MahjongMod.LOG.info("[mahjong] V 测试 {} → RESULT: {}（{}）", scenario,
                ok ? "PASS" : "FAIL", detail);
        mc.stop();
    }

    /** 入座之后用真实命令打一张，验证 /mahjong 的整条链（B1.5）。 */
    private static void devDiscard(MinecraftServer server) {        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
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
