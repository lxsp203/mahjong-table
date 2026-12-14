package mahjong.mc.mob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.network.PacketDistributor;
import mahjong.core.Seat;
import mahjong.game.GameEvent;
import mahjong.game.Table;
import mahjong.mc.anim.SeatMotion.Cue;
import mahjong.mc.net.ClientboundMobBubble;
import mahjong.mc.net.ClientboundMobBubble.Actor;
import mahjong.mc.net.ModNetwork;
import mahjong.mc.server.ServerTables;
import mahjong.mc.server.ServerTables.TableRef;

/** 只消费已发生的事件。台词与演出使用独立随机数，不改变发牌、AI 或响应期限。 */
public final class MobChat {
    private static final Map<TableRef, Scene> SCENES = new HashMap<>();
    private static final Map<TableRef, Set<UUID>> ARRIVALS = new HashMap<>();
    private static final String[] MAID = {"慢慢来，我等你。","这局真热闹。","下一张轮到谁啦？","大家都好认真呀。"};
    private static final String[] VILLAGER = {"哼，接着来。","这桌有点意思。","让我瞧瞧。","不急，再走一圈。"};

    private static final class Scene {
        final long session;
        long seq, nextSync, quiet, nextRequest, importantUntil;
        int hand;
        final Map<Seat, UUID> seats = new java.util.EnumMap<>(Seat.class);
        final Set<String> said = new HashSet<>();
        final Map<UUID, Long> nextLine = new HashMap<>();
        Scene(Table t) { session = t.session; seq = t.animSeq(); hand = t.handNumber(); }
    }
    private record Act(Cue cue, int focus, int river) {
        static final Act REST = new Act(Cue.REST, -1, -1);
    }
    private MobChat() {}

    static void arrived(TableRef key, UUID mob) {
        ARRIVALS.computeIfAbsent(key, k -> new HashSet<>()).add(mob);
    }

    public static void onTableTick(ServerLevel level, TableRef key, Table table, long now) {
        var bound = MobSeats.boundMobs(level, key);
        var arrived = ARRIVALS.remove(key);
        if (bound.isEmpty()) {
            if (SCENES.containsKey(key)) forget(level, key);
            return;
        }
        Scene scene = SCENES.get(key);
        if (scene == null || scene.session != table.session) {
            scene = new Scene(table);
            SCENES.put(key, scene);
        }
        boolean changed = scene.seats.size() != bound.size();
        for (var e : bound.entrySet()) {
            if (!e.getValue().getUUID().equals(scene.seats.get(e.getKey()))) changed = true;
        }
        if (changed) {
            scene.seats.clear();
            for (var e : bound.entrySet()) scene.seats.put(e.getKey(), e.getValue().getUUID());
            scene.nextLine.keySet().retainAll(scene.seats.values());
        }

        long delta = table.animSeq() - scene.seq;
        if (!changed && arrived == null && delta == 0 && now < scene.nextSync
                && scene.hand == table.handNumber()) return;
        if (scene.hand != table.handNumber()) {
            scene.said.clear();
            scene.hand = table.handNumber();
            scene.quiet = scene.importantUntil = 0;
        }
        scene.nextSync = now + 50;
        scene.seq = table.animSeq();
        Map<Seat, Act> plan = new java.util.EnumMap<>(Seat.class);
        int human = -1;
        for (Seat s : Seat.values()) {
            var p = table.player(s);
            if (p != null && p.human) { human = s.index(); break; }
        }
        if (arrived != null) for (var e : bound.entrySet()) {
            if (arrived.contains(e.getValue().getUUID())) plan.put(e.getKey(), new Act(Cue.ARRIVE, human, -1));
        }

        boolean humanPlayed = false;
        // 漏掉整段历史时只同步当前名单，避免重连或载入存档后补播。
        if (delta > 0 && delta <= 8) for (GameEvent event : table.recentEvents((int) delta)) {
            int actor = event.seat == null ? -1 : event.seat.index();
            int source = event.from == null ? -1 : event.from.index();
            if (event.type == GameEvent.Type.DISCARD) {
                var p = table.player(event.seat);
                humanPlayed |= p != null && p.human;
            }
            int river = event.type == GameEvent.Type.DISCARD && table.game() != null
                    ? Math.max(0, table.game().river(event.seat).size()-1) : -1;
            for (Seat s : bound.keySet()) {
                boolean owner = s == event.seat;
                Act a = switch (event.type) {
                    case DRAW, DRAW_KONG -> owner ? new Act(Cue.DRAW, actor, -1) : Act.REST;
                    case DISCARD -> new Act(owner ? Cue.PLAY : Cue.WATCH, actor, river);
                    case PONG, KONG_EXPOSED, KONG_CONCEALED, KONG_ADDED -> owner
                            ? new Act(event.type == GameEvent.Type.PONG ? Cue.PONG : Cue.KONG, source, -1)
                            : new Act(Cue.WATCH, actor, -2);
                    case WIN -> new Act(owner ? Cue.WIN : s == event.from ? Cue.LOSS : Cue.ADMIRE,
                            owner ? source : actor, -1);
                    case DRAW_GAME -> new Act(Cue.STALEMATE, human, -1);
                    default -> Act.REST;
                };
                if (a.cue.priority >= plan.getOrDefault(s, Act.REST).cue.priority) plan.put(s, a);
            }
        }
        Seat speaker = null;
        int priority = 0;
        boolean chatter = humanPlayed && now >= scene.quiet && ThreadLocalRandom.current().nextInt(10) == 0;
        for (var e : plan.entrySet()) {
            Cue c = e.getValue().cue;
            if (c == Cue.WATCH && (!chatter || now < scene.nextLine.getOrDefault(scene.seats.get(e.getKey()),0L))) continue;
            if (c == Cue.ARRIVE && now < scene.quiet) continue;
            if (c == Cue.PLAY || c == Cue.DRAW || c == Cue.LOSS || c == Cue.REST) continue;
            if (c == Cue.WATCH && speaker != null && priority == c.priority
                    && !ThreadLocalRandom.current().nextBoolean()) continue;
            if (c.priority > priority || c == Cue.WIN || (c == Cue.WATCH && priority == c.priority)) {
                speaker = e.getKey();
                priority = c.priority;
            }
        }
        publish(level, key, scene, bound, plan, speaker, now);
    }

    public static void request(ServerPlayer player, ClientboundMobBubble.Request msg) {
        var key = ServerTables.tableRefOf(player);
        if (key == null || !key.dimension().equals(player.level().dimension()) || !player.isAlive()
                || player.distanceToSqr(key.pos().getCenter()) > 81 || !msg.cue().social()) return;
        Scene scene = SCENES.get(key);
        var level = player.serverLevel();
        long now = level.getGameTime();
        if (scene == null || scene.session != msg.session()) return;
        if (now < scene.nextRequest || now < scene.importantUntil) {
            ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new mahjong.mc.net.ClientboundNotice(mahjong.game.NoticeKind.TOAST.ordinal(),
                            "稍等片刻，再打个招呼吧"));
            return;
        }
        var table = ServerTables.seatedTable(player);
        if (table == null || table.session != msg.session() || table.phase() == Table.Phase.CLOSED) return;
        var source = table.seatOf(player.getUUID());
        var target = Seat.of(msg.seat());
        var bound = MobSeats.boundMobs(level, key);
        var mob = bound.get(target);
        if (source == null || mob == null || !mob.getUUID().equals(msg.target())) return;
        scene.nextRequest = now + 70;
        publish(level, key, scene, bound, Map.of(target, new Act(msg.cue(), source.index(), -1)), target, now);
    }

    private static void publish(ServerLevel level, TableRef key, Scene scene, Map<Seat,Mob> bound,
                                Map<Seat,Act> plan, Seat speaker, long now) {
        List<Actor> actors = new ArrayList<>(bound.size());
        for (var e : bound.entrySet()) {
            var mob = e.getValue();
            boolean maid = !(mob instanceof Villager);
            Act act = plan.getOrDefault(e.getKey(), Act.REST);
            String line = speaker == e.getKey() ? line(scene, act.cue, maid) : "";
            if (!line.isEmpty()) {
                scene.quiet = now + 48;
                if (act.cue.priority >= Cue.PONG.priority) scene.importantUntil = now + act.cue.duration;
                scene.nextLine.put(mob.getUUID(), now + 100);
            }
            actors.add(new Actor(mob.getId(), mob.getUUID(), e.getKey().index(), maid,
                    act.cue, act.focus, act.river, line));
        }
        send(level, key, new ClientboundMobBubble(key.pos(), scene.session, scene.hand, actors));
    }

    private static String line(Scene scene, Cue cue, boolean maid) {
        String text = switch (cue) {
            case PONG -> maid ? "碰！等到啦。" : "碰！这张归我。";
            case KONG -> maid ? "杠！再摸一张。" : "杠！嘿嘿。";
            case WIN -> maid ? "胡啦！这局我赢了！" : "胡了！服气吧？";
            case STALEMATE -> maid ? "流局啦，再来一局？" : "啧，差一点。";
            case ADMIRE -> maid ? "这手真漂亮！" : "哼，好牌！";
            case ARRIVE -> maid ? "给我留了位置呀。" : "哼，算我一个。";
            case GREET -> maid ? "你好呀，请多指教！" : "嗯哼，坐稳了！";
            case PRAISE -> maid ? "谢谢夸奖！" : "嘿，有眼光。";
            case TEASE -> maid ? "下局可别小看我哦。" : "别得意得太早。";
            case AGAIN -> maid ? "好呀，我还坐这儿。" : "奉陪到底！";
            case WATCH -> {
                String[] lines = maid ? MAID : VILLAGER;
                int first = ThreadLocalRandom.current().nextInt(lines.length);
                for (int i=0; i<lines.length; i++) {
                    String l = lines[(first+i)%lines.length];
                    if (scene.said.add(l)) yield l;
                }
                yield "";
            }
            default -> "";
        };
        if (cue == Cue.ARRIVE && !scene.said.add(text)) return "";
        return text;
    }

    private static void send(ServerLevel level, TableRef key, ClientboundMobBubble packet) {
        var p = key.pos();
        ModNetwork.CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                p.getX()+2, p.getY()+1, p.getZ()+2, 48, level.dimension())), packet);
    }

    public static void forget(ServerLevel level, TableRef key) {
        Scene old = SCENES.remove(key);
        ARRIVALS.remove(key);
        if (old != null) send(level, key, new ClientboundMobBubble(key.pos(), old.session, old.hand, List.of()));
    }

    public static void clear() { SCENES.clear(); ARRIVALS.clear(); }
}
