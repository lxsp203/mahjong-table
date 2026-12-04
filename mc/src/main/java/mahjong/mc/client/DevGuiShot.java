package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.item.WalletItem;
import mahjong.mc.registry.ModItems;
import mahjong.mc.server.ServerTables;
import mahjong.mc.server.TableStore;

/**
 * <b>A0：六屏自动截图</b>。工作目录放一个 {@code .gui-shot} 就生效，跑完自己退出。
 *
 * <h2>为什么要有它</h2>
 *
 * <p>改界面的反馈循环原来是"改 → 启动客户端 → 人坐下 → 人看 → 人回来说哪里歪了"。
 * 六块界面各调几轮，光等这个就要一整天。有了它，改完跑一次，六张 PNG 直接躺在
 * {@code run/screenshots/} 里，<b>边框歪 1 px 这种问题不用再麻烦人</b>。</p>
 *
 * <h2>它和 {@code DevAutoShot}（{@code .shot}）的区别</h2>
 *
 * <p>那个是为"一局动画"设计的：自己摆场景、机位压到 17°/35°、一路拍到和牌推倒。
 * 这个只管界面，而且<b>不改世界</b> —— 它找一张已经存在的桌子坐下去，绝不 {@code buildScene}
 * （那会把玩家自己的桌子铲掉）。</p>
 *
 * <h2>顺序</h2>
 *
 * <pre>
 *   gui-1-hud        坐下、没有界面时的手牌 HUD
 *   gui-2-input      轮到你时自动弹出的选牌层
 *   gui-3-detail     M 详情
 *   gui-4-map        N 平面图
 *   gui-5-seat       J 座位面板
 * </pre>
 *
 * <p>结算面板（D4）不在这条链里：它要一整局打完才出现，用 {@code autotest-client.bat}
 * 那条路拍更省事。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DevGuiShot {

    /** 开发钩子：工作目录放一个同名文件就开跑。 */
    private static final Path FLAG = Path.of(".gui-shot");

    /** {@code -1} = 还没启动；{@code >= 0} = 正在跑的第几 tick。 */
    private static int tick = -1;
    /** 当前步骤。 */
    private static int step;
    /** 下一步最早在哪个 tick 执行（给 GUI 一帧时间画出来、给截图线程一点时间落盘）。 */
    private static int waitUntil;
    /** 这次用哪张桌子。 */
    private static BlockPos table;
    /** 已经叫过 {@code mc.stop()}，别再叫。 */
    private static boolean stopping;

    /** 找桌子最多等这么多 tick 就放弃。 */
    private static final int FIND_TABLE_BY = 200;
    /** 等"轮到你"最多等这么多 tick（筹备期 20 秒 + 发牌门约 3 秒，留一倍余量）。 */
    private static final int WAIT_INPUT_BY = 1400;
    /**
     * 等一局自然打完最多等这么多 tick（约 3 分钟）。
     *
     * <p>只有同时放了 {@code .autoplay-dev} 才会走到这一步 —— 那时 AI 替玩家打完整局，
     * 结算面板才会带真数据弹出来。</p>
     */
    private static final int WAIT_HAND_END_BY = 6000;
    /** 存在时：AI 代打，可以拍到"有数据的结算面板"。 */
    private static final Path AUTOPLAY_FLAG = Path.of(".autoplay-dev");

    private DevGuiShot() {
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
            MahjongMod.LOG.info("[mahjong] gui-shot armed（六屏截图）");
            // 无人值守：窗口失焦时单机世界会暂停，自动流程会永远等不到开局
            mc.options.pauseOnLostFocus = false;
            tick = 0;
        }
        tick++;
        if (mc.level == null || mc.player == null) {
            return;
        }
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        if (tick < waitUntil) {
            return;
        }
        advance(mc, server);
    }

    private static void advance(Minecraft mc, MinecraftServer server) {
        switch (step) {
            case 0 -> {
                // 等世界稳定再找桌子
                if (tick < 40) {
                    return;
                }
                ServerLevel level = server.overworld();
                Map<BlockPos, Table> all = TableStore.get(level).all();
                if (all.isEmpty()) {
                    if (tick > FIND_TABLE_BY) {
                        MahjongMod.LOG.info("[mahjong] gui-shot：世界里没有桌子，退出");
                        mc.stop();
                    }
                    return;
                }
                table = all.keySet().iterator().next();
                MahjongMod.LOG.info("[mahjong] gui-shot：用 {} 这张桌子", table.toShortString());
                sit(server, level);
                step = 1;
                waitUntil = tick + 3;
            }
            case 1 -> {
                // 等入座生效（服务端是异步的：坐下 → 下一拍才在驱动层登记）
                ServerPlayer player = server.getPlayerList().getPlayers().get(0);
                if (ServerTables.seatedTable(player) == null) {
                    if (tick > FIND_TABLE_BY + 60) {
                        MahjongMod.LOG.info("[mahjong] gui-shot：入座失败，退出");
                        mc.stop();
                    }
                    waitUntil = tick + 5;
                    return;
                }
                MahjongMod.LOG.info("[mahjong] gui-shot：已入座，开始拍 HUD");
                mc.setScreen(null);
                step = 2;
                waitUntil = tick + 5;
            }
            case 2 -> {
                // 等选牌层自己弹出来 —— 别手动 new，那条路会立刻被 tick() 关掉。
                // 看到之后还要再等 3 tick：Screenshot.grab 读的是**上一帧**的 framebuffer，
                // 屏幕刚设上的那一 tick 拍到的其实是"还没有这个界面"的那一帧（第一版就踩了）。
                if (mc.screen instanceof TableInputScreen) {
                    step = 3;
                    waitUntil = tick + 3;
                    return;
                }
                if (tick > WAIT_INPUT_BY) {
                    MahjongMod.LOG.info("[mahjong] gui-shot：等不到选牌层（tick {}），先拍后面的", tick);
                    step = 4;
                    waitUntil = tick + 2;
                }
            }
            case 3 -> {
                shot(mc, "gui-2-input");
                // 走 onClose 而不是 setScreen(null)：它会把这次"该你动"标记成已忽略，
                // 否则 ClientEvents 下一拍又把选牌层弹回来，后面几张就全被它挡住
                if (mc.screen instanceof TableInputScreen s) {
                    s.onClose();
                } else {
                    mc.setScreen(null);
                }
                step = 4;
                waitUntil = tick + 4;
            }
            case 4 -> {
                // HUD 放到这里才拍：这时候牌已经发完，手牌区才有牌（早拍只有空框）
                shot(mc, "gui-1-hud");
                step = 5;
                waitUntil = tick + 4;
            }
            case 5 -> {
                mc.setScreen(new TableScreen(table));
                step = 6;
                waitUntil = tick + 4;
            }
            case 6 -> {
                shot(mc, "gui-3-detail");
                mc.setScreen(new TableMapScreen(table));
                step = 7;
                waitUntil = tick + 4;
            }
            case 7 -> {
                shot(mc, "gui-4-map");
                mc.setScreen(new TableSeatScreen(table));
                step = 8;
                waitUntil = tick + 4;
            }
            case 8 -> {
                shot(mc, "gui-5-seat");
                // 结算面板：这一局还没打完，所以只会画"还没有结算数据"那一支 ——
                // 但足以验它的卡片尺寸/标题/按钮布局不崩、不溢出。
                mc.setScreen(new TableSettlementScreen(table));
                step = 9;
                waitUntil = tick + 4;
            }
            case 9 -> {
                shot(mc, "gui-6-settlement");
                mc.setScreen(null);
                // 如果同时放了 .autoplay-dev，AI 会替玩家把这一局打完，结算面板（带真数据）
                // 会在 1.5 秒后自己弹出来 —— 那才是真正要验的那一支。不然只拍到空态。
                step = Files.exists(AUTOPLAY_FLAG) ? 10 : 12;
                waitUntil = tick + 4;
            }
            case 10 -> {
                // 等一局自然结束（4 个 AI 打完大约 60–90 秒，给足余量）
                if (mc.screen instanceof TableSettlementScreen) {
                    step = 11;
                    waitUntil = tick + 4;
                    return;
                }
                if (tick > WAIT_HAND_END_BY) {
                    MahjongMod.LOG.info("[mahjong] gui-shot：等不到结算面板（tick {}），收工", tick);
                    step = 12;
                }
            }
            case 11 -> {
                shot(mc, "gui-7-settlement-data");
                step = 12;
                waitUntil = tick + 4;
            }
            default -> {
                if (!stopping) {
                    stopping = true;
                    MahjongMod.LOG.info("[mahjong] gui-shot：五张拍完，停客户端");
                    mc.stop();
                }
            }
        }
    }

    /** 给玩家一个装了钻的钱包，然后"右键"桌子入座（和在桌边右键是同一条服务端路径）。 */
    private static void sit(MinecraftServer server, ServerLevel level) {
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        ItemStack wallet = null;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.getItem() == ModItems.WALLET.get()) {
                wallet = s;
                break;
            }
        }
        if (wallet == null) {
            wallet = new ItemStack(ModItems.WALLET.get());
            player.getInventory().add(wallet);
        }
        WalletItem.fill(wallet, 100);
        player.getInventory().selected = 0;

        BlockState state = level.getBlockState(table);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(table),
                net.minecraft.core.Direction.UP, table, false);
        InteractionResult result = state.use(level, player, InteractionHand.MAIN_HAND, hit);
        MahjongMod.LOG.info("[mahjong] gui-shot 入座：{}", result);
    }

    /** 截图：落在 {@code run/screenshots/mahjong-gui-*.png}。 */
    private static void shot(Minecraft mc, String name) {
        net.minecraft.client.Screenshot.grab(mc.gameDirectory, "mahjong-" + name + ".png",
                mc.getMainRenderTarget(),
                c -> MahjongMod.LOG.info("[mahjong] screenshot {}: {}", name, c.getString()));
    }
}
