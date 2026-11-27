package mahjong.mc.server;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.layout.DealPlan;
import mahjong.mc.MahjongMod;

/**
 * 服务端驱动：每张桌子按自己的节奏推进一步，并按 B1.2 的定案管理区块强制加载。
 *
 * <pre>
 * 注册   方块实体 onLoad（放置 / 区块加载都会走到）
 * 注销   TableBlock.onRemove（拆桌 / 爆炸 / /setblock；区块卸载<b>不</b>触发）
 * 推进   每个 level tick 末尾，每 {@value #STEP_TICKS} tick 调一次 {@link Table#step()}
 * 加载   牌局 RUNNING 时对桌子占用的区块下 force-load ticket，局间释放（Q21）
 * </pre>
 *
 * <p><b>为什么不是一次 pump 跑到底</b>：一次 {@code pump()} 会把"推到轮到真人为止"的
 * 十几步塞进同一个 tick（B0 踩过，坑 #33）。这里一步一个节拍，服务器不会被某张桌子卡住。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ServerTables {

    /** 人机每几步走一步（20 tick = 1 秒；6 tick ≈ 0.3 秒，和 B0 的观感接近）。 */
    private static final int STEP_TICKS = 6;
    /** 一局结束后隔多少 tick 开下一局（演示模式；40 tick = 2 秒）。 */
    private static final int NEXT_HAND_DELAY = 40;
    /**
     * 开局后先等多久再让第一个动作发生：骰子 + 发牌 + 20 tick 余量。
     *
     * <p>牌局在服务端、动画在客户端，不压住的话"发牌还没放完就有人打牌"（实机踩到）。
     * 人类桌同样需要这段时间看牌，所以这属于牌桌节奏，不属于表现层。
     * 多留的 20 tick 是给"视图包晚到"的：客户端要收到换局才会开始播动画。</p>
     */
    private static final int DEAL_PAUSE = DealPlan.PRESENT_TICKS + 20;

    /** 每张桌子的下一次推进时刻。 */
    private static final Map<BlockPos, Long> NEXT_STEP = new HashMap<>();
    /** 每张桌子当前的强制加载状态（避免每 tick 重复下/撤 ticket）。 */
    private static final Map<BlockPos, Boolean> FORCED = new HashMap<>();
    /** 局间等待：什么时候开下一局。 */
    private static final Map<BlockPos, Long> NEXT_HAND = new HashMap<>();

    private ServerTables() {
    }

    public static void register(ServerLevel level, BlockPos master) {
        TableStore.get(level).getOrCreate(master).enableDemo();
    }

    public static void unregister(ServerLevel level, BlockPos master) {
        TableStore.get(level).remove(master);
        force(level, master, false);
        FORCED.remove(master);
        NEXT_STEP.remove(master);
        NEXT_HAND.remove(master);
    }

    /** 取某张桌子（不在服务端或没登记时返回 null）。 */
    public static Table table(Level level, BlockPos master) {
        if (!(level instanceof ServerLevel server)) {
            return null;
        }
        return TableStore.get(server).get(master);
    }

    @SubscribeEvent
    public static void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.level.isClientSide()) {
            return;
        }
        if (!(event.level instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        for (Map.Entry<BlockPos, Table> entry : TableStore.get(level).all().entrySet()) {
            BlockPos pos = entry.getKey();
            Table table = entry.getValue();

            // 1) 开局 / 下一局。B1.1 还没有入座，先由演示模式把牌局跑起来。
            drive(table, pos, now);

            // 2) 区块：局中强制加载，局间释放（B1.2，Q21）
            boolean want = table.phase() == Table.Phase.RUNNING;
            Boolean had = FORCED.get(pos);
            if (had == null || had != want) {
                force(level, pos, want);
                FORCED.put(pos, want);
            }

            // 3) 推进：每张桌子各走各的节奏
            Long next = NEXT_STEP.get(pos);
            if (next == null || now >= next) {
                NEXT_STEP.put(pos, now + STEP_TICKS);
                table.step();
                // 诊断：确认"开局 → 第一个动作"隔了发牌那么久（DEV 用，只在第 1 局打一条）
                if (table.handNumber() == 1 && table.game() != null
                        && table.game().actions().size() == 1) {
                    MahjongMod.LOG.info("[mahjong] {} 第一个动作", pos.toShortString());
                }
            }
        }
    }

    /**
     * 让桌子自己往下走：等着的开一局、打完的停几秒再开下一局。
     *
     * <p><b>B1.1 的临时逻辑</b>：演示模式替真人点"确认下一局"（规则 31 的流程照走，
     * 只是点头的是占位玩家）。B1.4 接上入座、B1.6 接上超时之后，这段换成真正的确认与超时。</p>
     */
    private static void drive(Table table, BlockPos pos, long now) {
        if (table.phase() == Table.Phase.WAITING) {
            NEXT_HAND.remove(pos);
            try {
                table.startHand();
                // 骰子 + 发牌放完之前不许有任何动作，否则动画没放完牌河就多了一张
                NEXT_STEP.put(pos, now + DEAL_PAUSE);
                if (table.handNumber() == 1) {
                    MahjongMod.LOG.info("[mahjong] {} 第 1 局开始，庄家 {}", pos.toShortString(), table.dealer());
                }
            } catch (IllegalStateException ex) {
                // 桌上没人（B1.4 之前只有演示占位玩家会在这里兜住）
                MahjongMod.LOG.debug("[mahjong] 开不了局：{}", ex.getMessage());
            }
            return;
        }
        if (table.phase() != Table.Phase.SETTLING || !table.isDemoMode()) {
            return;
        }
        Long at = NEXT_HAND.get(pos);
        if (at == null) {
            NEXT_HAND.put(pos, now + NEXT_HAND_DELAY);
            GameState g = table.game();
            if (g != null && g.endReason() == GameState.EndReason.WIN) {
                MahjongMod.LOG.info("[mahjong] {} 第 {} 局：{} 和牌 ×{}", pos.toShortString(),
                        table.handNumber(), table.dealer(), g.winResult().multiplier);
            } else if (g != null) {
                MahjongMod.LOG.info("[mahjong] {} 第 {} 局：{}", pos.toShortString(),
                        table.handNumber(), g.endReason());
            }
            return;
        }
        if (now < at) {
            return;
        }
        for (Seat s : Seat.values()) {
            Table.Player p = table.player(s);
            if (p != null && p.human) {
                table.confirm(p.id);
            }
        }
        if (table.allConfirmed()) {
            NEXT_HAND.remove(pos);
            try {
                table.startHand();
                NEXT_STEP.put(pos, now + DEAL_PAUSE);
            } catch (IllegalStateException ex) {
                MahjongMod.LOG.debug("[mahjong] 下一局开不了：{}", ex.getMessage());
            }
        }
    }

    /**
     * 对桌子占用的区块下 / 撤强制加载。
     *
     * <p>5×5 的桌子从角上放，最多跨 <b>2×2 = 4 个区块</b>（B1.2 的注意点）。</p>
     */
    private static void force(ServerLevel level, BlockPos master, boolean forced) {
        int x0 = master.getX() >> 4;
        int z0 = master.getZ() >> 4;
        int x1 = (master.getX() + 4) >> 4;
        int z1 = (master.getZ() + 4) >> 4;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                level.setChunkForced(cx, cz, forced);
            }
        }
    }
}
