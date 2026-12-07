package mahjong.mc.mob;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.network.PacketDistributor;

import mahjong.core.Seat;
import mahjong.game.Action;
import mahjong.game.GameState;
import mahjong.game.Table;
import mahjong.mc.net.ClientboundMobBubble;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.server.ServerTables;

/**
 * 出牌时的“桌边嘴替”：女仆会关心，村民会嘴臭。
 *
 * <p>触发点只有一个：<b>真人打出一张牌</b>（{@link Action.Type#DISCARD} 且座位是 human）。
 * 服务端从 {@code game.actions()} 的增量里看到这张牌，随机挑 1~2 个已入座的女仆/村民，
 * 发一条 {@link ClientboundMobBubble} 给追踪该实体的玩家，同时让它们转头看向出牌的人。</p>
 *
 * <p><b>为什么不在聊天栏</b>：这是头顶气泡，客户端自己画；聊天栏保持 E 组的 0 条。</p>
 *
 * <p><b>为什么转头要每 tick 写一次</b>：入座后的生物是 {@code setNoAi(true)} 定格的，
 * 但 TLM / 原版仍可能在实体 tick 里把 head yaw 拉回；本类在 {@code LevelTickEvent.END}
 * 之后执行，每 tick 重设一次，直到 3.5 秒的“注视窗口”结束。</p>
 */
public final class MobChat {

    private static final Random RNG = new Random();
    /** 一次真人出牌，只有这个概率真的冒泡（不是每张牌都说话）。 */
    private static final float SPEAK_CHANCE = 0.70f;
    /** 同一张桌子两次冒泡之间至少隔这么久（毫秒）。 */
    private static final long TABLE_COOLDOWN_MS = 2400;
    /** 同一个生物至少隔这么久才再说一句（毫秒）。 */
    private static final long SPEAK_COOLDOWN_MS = 5000;
    /** 转头看玩家的时长（tick）。 */
    private static final int GLANCE_TICKS = 60;

    /** 女仆：关心、偏软。 */
    private static final String[] MAID_LINES = {
            "别急，慢慢想，我等你。",
            "这张……真的要打吗？",
            "手气不好也没关系，我在呢。",
            "要不要先喝口水？",
            "我相信你，下一张会更好。",
            "对家好像听牌了，小心一点。",
            "牌从门前过，不如摸一个？",
            "输了也没关系，我陪你。",
            "你认真打牌的样子，真好看。",
            "别怕点炮，我帮你扇风。"
    };

    /** 村民：态度不好，但不至于骂人。 */
    private static final String[] VILLAGER_LINES = {
            "啧，这张也敢打？",
            "你到底会不会打牌？",
            "别磨蹭，快出牌。",
            "就这？我闭着眼都比你强。",
            "你是不是在喂牌？",
            "哼，运气好而已。",
            "这牌打得，啧啧。",
            "先打南，不输钱——你倒好，乱打。",
            "上家不打，下家不摸，懂不懂？",
            "牌品见人品啊。"
    };

    private static final Map<UUID, Long> LAST_SPOKE = new HashMap<>();
    private static final Map<ServerTables.TableRef, Long> LAST_TABLE_SPEAK = new HashMap<>();
    private static final Map<UUID, Glance> GLANCES = new HashMap<>();
    /** 每张桌子上次见到的 actions 数量，用来找“新打出的那张”。 */
    private static final Map<ServerTables.TableRef, Integer> LAST_ACTIONS = new HashMap<>();

    private record Glance(ServerLevel level, UUID player, long untilTick) {
    }

    private MobChat() {
    }

    /**
     * 每张桌子 tick 一次：看 {@code game.actions()} 的新增量里有没有真人 DISCARD。
     * 由 {@code ServerTables.onLevelTick} 在 {@code d.tick()} 之后调用。
     */
    public static void onTableTick(ServerLevel level, ServerTables.TableRef key,
                                   Table table, long now) {
        GameState game = table.game();
        if (game == null) {
            LAST_ACTIONS.put(key, 0);
            return;
        }
        int count = game.actions().size();
        Integer prev = LAST_ACTIONS.put(key, count);
        if (prev == null || count <= prev) {
            return;
        }
        for (int i = prev; i < count; i++) {
            Action action = game.actions().get(i);
            if (action.type != GameState.ActionType.DISCARD) {
                continue;
            }
            Table.Player player = table.player(action.seat);
            if (player == null || !player.human || player.uuid == null) {
                continue;
            }
            ServerPlayer serverPlayer = level.getServer().getPlayerList().getPlayer(player.uuid);
            if (serverPlayer != null) {
                speak(level, key, serverPlayer, now);
            }
        }
    }

    /**
     * 随机挑**一个**在座生物说一句，并让它看向出牌的人。
     *
     * <p>频率控制有三道闸：</p>
     * <ul>
     *   <li>每次真人出牌只有 {@link #SPEAK_CHANCE} 的概率真的冒泡；</li>
     *   <li>同一张桌子两次冒泡至少隔 {@link #TABLE_COOLDOWN_MS}；</li>
     *   <li>同一个生物至少隔 {@link #SPEAK_COOLDOWN_MS}。</li>
     * </ul>
     * <p>这样一局下来是“偶尔插一句”，不是每张牌都刷屏。</p>
     */
    private static void speak(ServerLevel level, ServerTables.TableRef key,
                              ServerPlayer player, long now) {
        long wall = System.currentTimeMillis();
        Long lastTable = LAST_TABLE_SPEAK.get(key);
        if (lastTable != null && wall - lastTable < TABLE_COOLDOWN_MS) {
            return;
        }
        if (RNG.nextFloat() > SPEAK_CHANCE) {
            return;
        }
        Map<Seat, Mob> bound = MobSeats.boundMobs(level, key);
        if (bound.isEmpty()) {
            return;
        }
        List<Mob> mobs = new ArrayList<>(bound.values());
        Collections.shuffle(mobs, RNG);
        for (Mob mob : mobs) {
            long last = LAST_SPOKE.getOrDefault(mob.getUUID(), 0L);
            if (wall - last < SPEAK_COOLDOWN_MS) {
                continue;
            }
            LAST_SPOKE.put(mob.getUUID(), wall);
            LAST_TABLE_SPEAK.put(key, wall);
            boolean villager = mob instanceof Villager;
            String text = villager
                    ? VILLAGER_LINES[RNG.nextInt(VILLAGER_LINES.length)]
                    : MAID_LINES[RNG.nextInt(MAID_LINES.length)];
            ModNetwork.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> mob),
                    new ClientboundMobBubble(mob.getId(), villager ? 1 : 0, text));
            GLANCES.put(mob.getUUID(), new Glance(level, player.getUUID(),
                    now + GLANCE_TICKS));
            return;
        }
    }

    /** 每 tick 把“注视窗口”内的生物头转向出牌玩家。 */
    public static void tick(ServerLevel level, long now) {
        if (GLANCES.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Glance>> it = GLANCES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Glance> entry = it.next();
            Glance glance = entry.getValue();
            if (glance.level() != level) {
                continue;
            }
            Entity entity = level.getEntity(entry.getKey());
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(glance.player());
            if (entity == null || player == null || now > glance.untilTick()) {
                it.remove();
                continue;
            }
            if (entity instanceof LivingEntity living) {
                face(living, player);
            }
        }
    }

    private static void face(LivingEntity entity, ServerPlayer player) {
        double dx = player.getX() - entity.getX();
        double dz = player.getZ() - entity.getZ();
        double dy = player.getEyeY() - (entity.getY() + entity.getEyeHeight());
        double flat = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx))) - 90.0f;
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(0.001, flat))));
        pitch = Mth.clamp(pitch, -45.0f, 45.0f);
        entity.setYHeadRot(yaw);
        entity.setYBodyRot(yaw);
        entity.setYRot(yaw);
        entity.setXRot(pitch);
    }

    /** 拆桌时清掉这张桌子的增量计数（绑定由 MobSeats 释放）。 */
    public static void forget(ServerTables.TableRef key) {
        LAST_ACTIONS.remove(key);
        LAST_TABLE_SPEAK.remove(key);
    }

    public static void clear() {
        LAST_SPOKE.clear();
        LAST_TABLE_SPEAK.clear();
        GLANCES.clear();
        LAST_ACTIONS.clear();
    }
}
