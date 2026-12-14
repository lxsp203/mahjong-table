package mahjong.mc.client;

import mahjong.mc.layout.TableSize;
import java.nio.file.Files;
import java.nio.file.Path;

import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;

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
import mahjong.mc.anim.ArmRig.Point;
import mahjong.mc.anim.ArmRig.Side;
import mahjong.mc.anim.HandPose;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.item.WalletItem;
import mahjong.mc.layout.TableStyle;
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
 * <p>摆的场景在 (0, 100)：13×13 石台 + 4×4 牌桌，玩家站在东家位置（离桌心 2.78、俯角 18°）。</p>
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
    static final boolean GUEST_SCAN = Files.exists(FLAG) && Files.exists(Path.of(".guest-scan"));
    static final boolean PICK_SCAN = Files.exists(FLAG) && Files.exists(Path.of(".pick-scan"));
    static int picked;
    static boolean pickFailed;
    static void capturePick(Minecraft mc) {
        if (picked < 3) shot(mc, "pick-" + picked);
    }
    private static final boolean SCAN = Files.exists(Path.of(".arm-scan"));
    private static int captured = 0;
    private static final boolean STYLE_SCAN = Files.exists(Path.of(".style-scan"));
    private static final boolean STYLE_RELOAD = Files.exists(Path.of(".style-reload"));
    private static final boolean FINISH_SCAN = Files.exists(Path.of(".finish-scan"));
    private static int savedFov;
    private static TableSkins.Finish savedTable, savedTiles;

    /** 仅在隔离的单机截图世界中依次验收桌体、材质切换及牌面。 */
    private static void finishes(Minecraft mc, MinecraftServer server) {
        switch (tick) {
            case 42 -> {
                mc.options.hideGui = true;
                savedFov = mc.options.fov().get();
                savedTable = TableSkins.table;
                savedTiles = TableSkins.tiles;
                mc.options.fov().set(52);
                moveCamera(server, 4.45, 100, -2.25, 63, 11);
            }
            case 52 -> shot(mc, "furniture");
            case 53 -> {
                mc.options.fov().set(savedFov);
                moveCamera(server, 2.7784, 100, 0, 90, 18);
            }
            case 155 -> skin("ebony", "blue");
            case 168 -> shot(mc, "blue");
            case 169 -> skin("walnut", "amber");
            case 183 -> shot(mc, "amber");
            case 184 -> skin(savedTable.tableId, savedTiles.tileId);
            case 245 -> {
                mc.options.fov().set(30);
                mc.player.setXRot(29);
            }
            case 258 -> shot(mc, "detail");
            case 259 -> {
                mc.options.fov().set(savedFov);
                mc.player.setXRot(TableSize.STANDARD.seatedPitch());
            }
            default -> { }
        }
    }

    private static void skin(String table, String tile) {
        net.minecraftforge.client.ClientCommandHandler.runCommand("mahjongskin table " + table);
        net.minecraftforge.client.ClientCommandHandler.runCommand("mahjongskin tile " + tile);
        MahjongMod.LOG.info("[mahjong] skin {} / {}", TableSkins.table.tableId, TableSkins.tiles.tileId);
    }


    static boolean elbowView() {
        return SCAN && captured == 3 && !hoverShot && tick <= 1200;
    }

    private static Vector3f vec(Point p) {
        return new Vector3f((float) p.x(), (float) p.y(), (float) p.z());
    }

    /** 仅开发截图。把中间选牌动作转到侧面放大，检查肘部内外侧及袖层。 */
    static void poseElbow(PoseStack pose, int seat, Side side, HandPose hand) {
        var bones = hand.solve(seat, side);
        Point middle = bones.shoulder().plus(bones.wrist()).times(.5);
        Point origin = HandPose.local(seat, 0, .08, -1.15);
        var x = vec(bones.wrist().minus(bones.shoulder())).normalize();
        var y = vec(middle.minus(bones.elbow())).normalize();
        var z = x.cross(y, new Vector3f()).normalize();
        var tx = vec(HandPose.local(seat, side.sign(), 0, 0));
        var ty = vec(HandPose.local(seat, 0, 1, -.28)).normalize();
        var tz = tx.cross(ty, new Vector3f());
        var rotation = new Matrix3f(tx, ty, tz).mul(new Matrix3f(x, y, z).transpose());
        pose.translate(origin.x(), origin.y(), origin.z());
        pose.mulPose(new Quaternionf().setFromNormalized(rotation));
        pose.scale(1.48f, 1.48f, 1.48f);
        pose.translate(-middle.x(), -middle.y(), -middle.z());
    }

    static int scanSlot() {
        if (!SCAN || tick < 0 || hoverShot || tick > 1200) return -1;
        return switch (captured) {
            case 0 -> 0;
            case 1 -> 13;
            default -> 6;
        };
    }

    private static int hoverAt = -1;
    /** P2.4b：和牌推倒的中间帧（结算面板延迟 1.5s，正好拍得到）。 */
    private static boolean pushShot;
    private static boolean flightShot, throwShot, rollShot, catchShot, returnShot;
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

        if (STYLE_SCAN || STYLE_RELOAD) {
            styleScan(mc, server);
            return;
        }
        if (GUEST_SCAN) guestScan(mc, server);
        if (FINISH_SCAN && tick <= 259) finishes(mc, server);
        if (Files.exists(IDLE_FLAG) && tick > 400) {
            float deal = TableBlockEntity.lastDealTicks;
            if (!rollShot && deal > -36 && deal < -25) {
                rollShot = true;
                shot(mc, "rolling");
            }
            if (!flightShot && deal > 24 && deal < 40) {
                flightShot = true;
                shot(mc, "flight");
            }
            if (!catchShot && mc.level.getBlockEntity(new BlockPos(-2, 100, -2)) instanceof TableBlockEntity desk) {
                var frame = desk.frame();
                for (var m : frame.motions()) {
                    if (desk.viewerSeat() >= 0 && m.source().zone() == mahjong.mc.layout.PlacedTile.Zone.WALL
                            && m.target().face() == mahjong.mc.layout.Layout.outward(desk.viewerSeat())
                            && m.progress(frame.ms()) > .72 && m.progress(frame.ms()) < .99) {
                        catchShot = true;
                        shot(mc, "catch");
                        break;
                    }
                }
            }
            if ((!throwShot || (SCAN && !returnShot)) && ClientEvents.devClicks() > 0
                    && mc.level.getBlockEntity(new BlockPos(-2, 100, -2)) instanceof TableBlockEntity be
                    && be.animation() != null && be.animation().release() != null) {
                var motion = be.animation().release();
                long now = TableBlockEntity.nowMs();
                double progress = motion.progress(now);
                if (!throwShot && progress > 0.26 && progress < 0.8) {
                    throwShot = true;
                    shot(mc, "throw");
                }
                long elapsed = now - motion.startMs();
                if (SCAN && !returnShot && elapsed >= 290 && elapsed < 370) {
                    returnShot = true;
                    shot(mc, "return");
                }
            }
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
            mc.player.setXRot(TableSize.STANDARD.seatedPitch());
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
        } else if (!hoverShot && tick > 500 && (SCAN || Files.exists(ARM_HOVER_FLAG))
                && mc.screen instanceof TableInputScreen screen && screen.handCount() >= 1) {
            // 扫描模式额外等摸牌和手臂过渡结束。
            if (hoverAt < 0) {
                hoverAt = tick + (SCAN ? 13 : 4);
            } else if (tick >= hoverAt) {
                shot(mc, switch (captured) {
                    case 0 -> "hover";
                    case 1 -> "right";
                    case 2 -> "middle";
                    case 3 -> "elbow";
                    case 4 -> "engraving";
                    case 5 -> "blue-play";
                    default -> "amber-play";
                });
                captured++;
                if (FINISH_SCAN && SCAN) {
                    switch (captured) {
                        case 4 -> {
                            mc.options.fov().set(30);
                            mc.player.setXRot(29);
                        }
                        case 5 -> {
                            mc.options.fov().set(savedFov);
                            mc.player.setXRot(23);
                            TableSkins.table = TableSkins.tiles = TableSkins.Finish.BLUE;
                        }
                        case 6 -> TableSkins.table = TableSkins.tiles = TableSkins.Finish.AMBER;
                        case 7 -> {
                            TableSkins.table = savedTable;
                            TableSkins.tiles = savedTiles;
                            mc.player.setXRot(TableSize.STANDARD.seatedPitch());
                        }
                        default -> { }
                    }
                }
                hoverShot = !SCAN || captured >= (FINISH_SCAN ? 7 : 4);
                hoverAt = -1;
                MahjongMod.LOG.info("[mahjong] shot(hover) at tick {}", tick);
            }
        } else if (tick > 330 && vtest.isEmpty()) {
            hoverAt = -1;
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
                } else if (tick > 2300) {
                    MahjongMod.LOG.info("[mahjong] 等不到本局结束，直接停（tick {}）", tick);
                    finish(mc, "等不到本局结束");
                }
            } else if (tick == endShot + 8 && !pushShot) {
                // P2.4b：赢家整手正在立→平（约 0.74s），结算面板被 ClientEvents 延迟 1.5s
                pushShot = true;
                shot(mc, "push");
            } else if (tick == endShot + 20) {
                shot(mc, "hand-over");
                if (GUEST_SCAN) server.execute(() -> {
                    var world = server.overworld();
                    var pos = new BlockPos(-2,100,-2);
                    mahjong.mc.mob.MobSeats.releaseTable(world, ServerTables.ref(world,pos));
                });
            } else if (tick == endShot + 60) {
                MahjongMod.LOG.info("[mahjong] dev auto-shot done, stopping");
                finish(mc, "一局打完");
            }
        }
    }

    /**
     * 收尾：如果这次是"自动点击"验收（{@code .click}），写一份报告再退出。
     *
     * <p>常规判据有两条：<b>真的点到了按钮</b>（≥ 5 次），以及<b>这一局真的打完了</b>。
     * .pick-scan 还要求成功点击 3D 手牌至少三次且没有误点。
     * 光看到界面弹出不算 —— 那可能只是画出来了、点下去没反应。</p>
     */
    private static void finish(Minecraft mc, String why) {
        if (!Files.exists(Path.of(".click"))) {
            mc.stop();
            return;
        }
        int clicks = ClientEvents.devClicks();
        boolean ok = clicks >= 5 && endShot >= 0 && (!PICK_SCAN || picked >= 3 && !pickFailed);
        if (GUEST_SCAN) ok &= guestGreet && guestSelf && guestTease && guestEnd && guestReleased && !guestFailed
                && (!guestMaid || TableGuests.maidArmsSeen);
        String text = "mahjong 客户端自动验收（.click）\n\n"
                + "为什么停：" + why + "\n"
                + (PICK_SCAN ? "3D 点牌次数：" + picked + "，异常：" + pickFailed + "\n" : "")
                + (GUEST_SCAN ? "guest-test greet=" + guestGreet + " self=" + guestSelf + " tease=" + guestTease
                + " end=" + guestEnd + " release=" + guestReleased + " maid=" + guestMaid
                + " arms=" + TableGuests.maidArmsSeen + " failed=" + guestFailed + "\n" : "")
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

    /** .shot + .style-scan 用真实命令和按钮检查两张桌子。重启同一存档时用 .style-reload。 */
    private static void styleScan(Minecraft mc, MinecraftServer server) {
        BlockPos a = new BlockPos(-2, 100, -2);
        BlockPos b = new BlockPos(-2, 100, 4);
        TableStyle mixed = new TableStyle("ebony", "amber");
        if (STYLE_RELOAD) {
            if (tick == 100) {
                checkStyles(a, b, mixed, "reload");
                mc.stop();
            }
            return;
        }
        switch (tick) {
            case 40 -> server.execute(() -> {
                buildScene(server);
                ServerTables.devPlaceTable(server.overworld(), b);
                server.getPlayerList().getPlayers().get(0).setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                        new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BRUSH));
            });
            case 75 -> {
                var hit = mc.player.pick(4.5, 1, false);
                if (hit instanceof net.minecraft.world.phys.BlockHitResult block && mc.gameMode != null) {
                    mc.gameMode.useItemOn(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND, block);
                }
            }
            case 140, 175, 220 -> mc.player.connection.sendCommand("mahjong style");
            case 93, 234 -> {
                clickStyle(mc, "雨过天青");
                clickStyle(mc, "琥珀");
            }
            case 100 -> shot(mc, "style-panel");
            case 105, 241 -> clickStyle(mc, "保存本桌外观");
            case 130 -> checkStyles(a, b, mixed, "save");
            case 155 -> {
                clickStyle(mc, "绛云红");
                clickStyle(mc, "取消");
            }
            case 170 -> checkStyles(a, b, mixed, "cancel");
            case 190 -> {
                clickStyle(mc, "跟随玩家个人偏好");
                clickStyle(mc, "保存本桌外观");
            }
            case 212 -> checkStyles(a, b, TableStyle.LOCAL, "reset");
            case 255 -> {
                checkStyles(a, b, mixed, "mixed");
                mc.options.hideGui = true;
                mc.options.fov().set(60);
                server.execute(() -> {
                    var p = server.getPlayerList().getPlayers().get(0);
                    p.setGameMode(GameType.SPECTATOR);
                    moveCamera(server, 6.2, 105, 3.25, 90, 44);
                });
            }
            case 276 -> shot(mc, "style-pair");
            case 281 -> {
                savedTable = TableSkins.table;
                savedTiles = TableSkins.tiles;
                TableSkins.table = TableSkins.tiles = TableSkins.Finish.JADE;
                server.execute(() -> moveCamera(server, 0, 103.00, 6, 90, 90));
            }
            case 300 -> shot(mc, "top-jade");
            case 303 -> TableSkins.table = TableSkins.tiles = TableSkins.Finish.BLUE;
            case 312 -> shot(mc, "top-blue");
            case 315 -> TableSkins.table = TableSkins.tiles = TableSkins.Finish.AMBER;
            case 324 -> shot(mc, "top-amber");
            case 330 -> {
                TableSkins.table = savedTable;
                TableSkins.tiles = savedTiles;
                mc.stop();
            }
        }
    }

    private static void checkStyles(BlockPos a, BlockPos b, TableStyle expected, String phase) {
        var level = Minecraft.getInstance().level;
        boolean pass = level.getBlockEntity(a) instanceof TableBlockEntity
                && level.getBlockEntity(b) instanceof TableBlockEntity
                && expected.equals(TableSkins.styleAt(a)) && TableSkins.styleAt(b).equals(TableStyle.LOCAL);
        if (pass) {
            TableSize size = TableBlock.size(level.getBlockState(a));
            for (BlockPos master : new BlockPos[]{a,b}) {
                for (int x=0; x<size.side; x++) for (int z=0; z<size.side; z++) {
                    pass &= level.getBlockEntity(master.offset(x,0,z)) instanceof TableBlockEntity part
                            && part.size() == size && part.masterPos().equals(master);
                }
            }
            MahjongMod.LOG.info("[mahjong] table-size {}", size);
        }
        MahjongMod.LOG.info("[mahjong] style-test {} {} A={} B={}", phase, pass ? "PASS" : "FAIL",
                TableSkins.styleAt(a), TableSkins.styleAt(b));
    }

    private static void clickStyle(Minecraft mc, String text) {
        if (mc.screen instanceof TableStyleScreen screen) {
            for (var child : screen.children()) {
                if (child instanceof net.minecraft.client.gui.components.Button button
                        && button.active && button.getMessage().getString().equals(text)) {
                    button.onPress();
                    return;
                }
            }
        }
        MahjongMod.LOG.error("[mahjong] style-test button FAIL {}", text);
    }

    /** 仅测试世界启用。让村民和装有打麻将任务的女仆正常寻路、入座。 */
    private static boolean guestFailed, guestGreet, guestTease, guestEnd, guestMaid, guestReleased;
    private static int greetTick = -1;
    private static boolean guestSelf, sentSelf;
    private static volatile String guestSkin;

    static boolean testGreeting(TableInputScreen input) {
        if (greetTick >= 0) return tick - greetTick < 34;
        greetTick = tick;
        // 先用真实按钮进入并取消，再使用当前绑定发送。
        var mc = Minecraft.getInstance();
        clickGuest(mc,"互动");
        if (mc.screen instanceof GuestScreen menu) menu.onClose();
        guestFailed |= !(mc.screen instanceof TableInputScreen back
                && back.keyPressed(ClientSetup.INTERACT.getKey().getValue(),0,0) && mc.screen instanceof GuestScreen);
        return true;
    }

    static void checkGuests(mahjong.mc.net.ClientboundMobBubble msg) {
        if (!msg.table().equals(new BlockPos(-2,100,-2))) return;
        int speakers = 0;
        for (var a : msg.actors()) {
            if (!a.text().isEmpty()) speakers++;
            guestMaid |= a.maid();
            switch (a.cue()) {
                case GREET -> {
                    guestFailed |= a.seat()!=2 || (sentSelf ? guestSelf : guestGreet);
                    if (sentSelf) guestSelf = true;
                    else guestGreet = true;
                }
                case TEASE -> { guestFailed |= guestTease || a.seat()!=1; guestTease = true; }
                case PRAISE -> guestFailed = true; // 冷却期间发出的重复请求
                case WIN, ADMIRE, STALEMATE -> guestEnd = true;
                default -> { }
            }
        }
        guestFailed |= speakers > 1;
        if (guestEnd && msg.actors().isEmpty()) guestReleased = true;
    }

    private static void guestScan(Minecraft mc, MinecraftServer server) {
        BlockPos pos = new BlockPos(-2,100,-2);
        if (greetTick >= 0) switch (tick - greetTick) {
            case 4 -> clickGuest(mc,"西 ");
            case 7 -> shot(mc,"guests-self");
            case 10 -> {
                if (Files.exists(Path.of(".guest-skin"))) {
                    var state = mahjong.mc.net.ClientSeatStates.get(pos);
                    var actor = state == null ? null : TableGuests.at(pos,state.session,2);
                    var entity = actor == null ? null : mc.level.getEntity(actor.id());
                    try {
                        guestFailed |= entity == null || guestSkin == null ||
                                !guestSkin.equals(entity.getClass().getMethod("getModelId").invoke(entity));
                    } catch (ReflectiveOperationException ex) { guestFailed = true; }
                }
                TableGuests.maidArmsSeen = false;
                sentSelf = true;
                clickGuest(mc,"打招呼");
                guestFailed |= !(mc.screen instanceof TableInputScreen);
            }
            case 20 -> shot(mc,"guests-after");
            case 21 -> { mc.options.fov().set(40); mc.player.setXRot(9); }
            case 26 -> {
                shot(mc,"guests-skin");
                guestFailed |= !guestSelf || (guestMaid && !TableGuests.maidArmsSeen);
            }
            case 30 -> { mc.options.fov().set(savedFov); mc.player.setXRot(16); }
        }
        switch (tick) {
            case 215 -> server.execute(() -> {
                var level = server.overworld();
                var registry = net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES;
                var maid = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("touhou_little_maid","maid");
                for (int i=1; i<4; i++) {
                    boolean isMaid = i==2 && registry.containsKey(maid);
                    var type = isMaid ? registry.getValue(maid) : net.minecraft.world.entity.EntityType.VILLAGER;
                    if (type != null && type.create(level) instanceof net.minecraft.world.entity.Mob mob) {
                        double[] a = TableSize.STANDARD.seat(i);
                        mob.setHealth(mob.getMaxHealth());
                        mob.moveTo(a[0]*1.4,100,a[1]*1.4,0,0);
                        mob.setPersistenceRequired();
                        level.addFreshEntity(mob);
                        if (isMaid) mahjong.mc.mob.MaidTaskBridge.get().setMahjongTask(mob);
                    }
                }
            });
            case 263 -> { mc.options.hideGui = false; mc.player.setXRot(15); }
            case 316 -> shot(mc, "guests-arrived");
            case 340 -> mc.setScreen(new TableScreen(pos));
            case 346 -> clickGuest(mc, "互动");
            case 350 -> clickGuest(mc, "西 ");
            case 354 -> shot(mc, "guests-menu");
            case 358 -> clickGuest(mc, "打招呼");
            case 384 -> {
                var state = mahjong.mc.net.ClientSeatStates.get(pos);
                var a = state == null ? null : TableGuests.at(pos,state.session,2);
                if (a != null) mahjong.mc.net.ModNetwork.CHANNEL.sendToServer(
                        new mahjong.mc.net.ClientboundMobBubble.Request(state.session,2,a.uuid(),
                                mahjong.mc.anim.SeatMotion.Cue.PRAISE));
                else guestFailed = true;
            }
            case 366 -> { savedFov = mc.options.fov().get(); mc.options.fov().set(40); mc.player.setXRot(9); }
            case 370 -> shot(mc, "guests-greet");
            case 377 -> shot(mc, "guests-wave");
            case 381 -> { mc.options.fov().set(savedFov); mc.player.setXRot(15); }
            case 395 -> mc.setScreen(new GuestScreen(pos));
            case 398,402,406 -> clickGuest(mc, "本机显示");
            case 399 -> guestFailed |= TableGuests.mode != TableGuests.Mode.MOTION;
            case 403 -> guestFailed |= TableGuests.mode != TableGuests.Mode.OFF;
            case 409 -> {
                guestFailed |= TableGuests.mode != TableGuests.Mode.FULL;
                mc.setScreen(null);
            }
            case 415 -> {
                if (Files.exists(Path.of(".guest-skin"))) server.execute(() -> {
                    var level = server.overworld();
                    var mob = mahjong.mc.mob.MobSeats.boundMobs(level,ServerTables.ref(level,pos)).get(mahjong.core.Seat.WEST);
                    if (mob == null) return;
                    try {
                        var before = mob.getClass().getMethod("getModelId").invoke(mob);
                        var next = Files.readString(Path.of(".guest-skin")).trim();
                        if (next.equals(before)) return;
                        mob.getClass().getMethod("setModelId",String.class).invoke(mob,next);
                        guestSkin = next;
                        MahjongMod.LOG.info("[mahjong] guest-test skin {} -> {}",before,next);
                    } catch (ReflectiveOperationException | java.io.IOException ex) {
                        MahjongMod.LOG.error("[mahjong] guest-test skin",ex);
                    }
                });
            }
            case 436 -> {
                mc.player.setYRot(48);
                net.minecraft.client.KeyMapping.click(ClientSetup.INTERACT.getKey());
            }
            case 441 -> clickGuest(mc, "开个玩笑");
            case 453 -> shot(mc, "guests-tease");
            case 459 -> { mc.player.setYRot(90); mc.player.setXRot(16); }
            case 625 -> shot(mc, "guests-play");
        }
    }

    private static void clickGuest(Minecraft mc, String label) {
        if (mc.screen != null) for (var child : mc.screen.children()) {
            if (child instanceof net.minecraft.client.gui.components.Button b && b.active
                    && b.getMessage().getString().contains(label)) {
                b.onPress();
                return;
            }
        }
        guestFailed = true;
        MahjongMod.LOG.error("[mahjong] guest-test button FAIL {}", label);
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
            for (int z = -8; z <= (STYLE_SCAN ? 14 : 8); z++) {
                level.setBlockAndUpdate(new BlockPos(x, oy - 1, z),
                        Blocks.SMOOTH_STONE.defaultBlockState());
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlockAndUpdate(new BlockPos(x, oy + dy, z),
                            Blocks.AIR.defaultBlockState());
                }
            }
        }
        // 俯视机位站的小柱子
        for (int dy = 0; !STYLE_SCAN && dy <= 1; dy++) {
            level.setBlockAndUpdate(new BlockPos(4, oy + dy, 4),
                    Blocks.SMOOTH_STONE.defaultBlockState());
        }

        // 桌子 16 块，主块在 (-2, oy, -2)，桌心在 (0, oy, 0)
        for (int dx = 0; dx < TableSize.STANDARD.side; dx++) {
            for (int dz = 0; dz < TableSize.STANDARD.side; dz++) {
                level.setBlockAndUpdate(new BlockPos(-2 + dx, oy, -2 + dz),
                        ModBlocks.TABLE.get().defaultBlockState()
                                .setValue(TableBlock.PART, TableSize.STANDARD.part(dx, dz)));
            }
        }

        level.setDayTime(6000);
        level.setWeatherParameters(6000, 0, false, false);

        ServerPlayer p = server.getPlayerList().getPlayers().get(0);
        p.teleportTo(level, TableSize.STANDARD.seat(0)[0], oy, 0, 90f, 18f);
        MahjongMod.LOG.info("[mahjong] dev scene built, player at {}", p.position());
    }
}
