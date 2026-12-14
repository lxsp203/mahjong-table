package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

import mahjong.mc.MahjongMod;
import mahjong.mc.anim.ArmRig;
import mahjong.mc.anim.SeatMotion;
import mahjong.mc.anim.SeatMotion.Cue;
import mahjong.mc.net.ClientboundMobBubble;
import mahjong.mc.net.ClientboundMobBubble.Actor;

/** 渲染期间才借用模型朝向，不改实体碰撞、导航、任务或存档。 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, value = Dist.CLIENT)
public final class TableGuests {
    enum Mode {
        FULL("完整"), MOTION("仅动作"), OFF("关闭");
        final String label;
        Mode(String label) { this.label = label; }
    }
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("mahjong-guests.txt");
    static Mode mode = readMode();
    private static final Map<Integer, Guest> GUESTS = new HashMap<>();
    private static long tick;
    static boolean maidArmsSeen;

    private static Mode readMode() {
        try {
            if (Files.exists(FILE)) return Mode.valueOf(Files.readString(FILE).trim());
        } catch (IOException | IllegalArgumentException ignored) { }
        return Mode.FULL;
    }
    static void cycle() {
        mode = Mode.values()[(mode.ordinal()+1)%Mode.values().length];
        ClientBubbles.clear();
        for (Guest g : GUESTS.values()) {
            g.speech = null;
            if (mode == Mode.OFF) { g.cue = Cue.REST; g.from = null; }
        }
        try { Files.writeString(FILE, mode.name()); }
        catch (IOException e) { MahjongMod.LOG.warn("[mahjong] 未保存桌边互动偏好", e); }
    }

    static final class Guest {
        final BlockPos table;
        final long session;
        final int hand;
        final Actor actor;
        long seen, start, speakAt;
        Cue cue = Cue.REST, speechCue = Cue.REST;
        double face, landing;
        String speech;
        SeatMotion.Pose from;
        SeatMotion.Arms arms;
        Runnable restore;
        Guest(ClientboundMobBubble msg, Actor a) {
            table = msg.table();
            session = msg.session();
            hand = msg.hand();
            actor = a;
        }
        SeatMotion.Pose pose(double time) {
            double age = time - start;
            var pose = SeatMotion.sample(cue, actor.maid(), age, time + actor.id()*23., face, landing);
            return from != null && age < 4 ? from.mix(pose, Math.max(0, age*.25)) : pose;
        }
        void act(Actor a) {
            seen = tick;
            if (a.cue() == Cue.REST || mode == Mode.OFF) return;
            if (a.cue().priority < cue.priority && tick - start < cue.duration - 3) return;
            from = pose(tick);
            cue = a.cue();
            start = tick;
            face = SeatMotion.heading(a.seat(), a.focus(), -1);
            landing = a.river() == -1 ? face : SeatMotion.heading(a.seat(), a.focus(), a.river());
            if (!a.text().isEmpty() && mode == Mode.FULL) {
                for (var guest : GUESTS.values()) if (table.equals(guest.table)) guest.speech = null;
                speech = a.text();
                speechCue = cue;
                speakAt = tick + (cue == Cue.WATCH ? 7 : 3);
            }
        }
    }

    public static void receive(ClientboundMobBubble msg) {
        if (Minecraft.getInstance().level == null) return;
        if (DevAutoShot.GUEST_SCAN) DevAutoShot.checkGuests(msg);
        GUESTS.values().removeIf(g -> {
            if (!g.table.equals(msg.table())) return false;
            if (g.session == msg.session() && g.hand == msg.hand() && msg.actors().stream()
                    .anyMatch(a -> a.id() == g.actor.id() && a.uuid().equals(g.actor.uuid())
                            && a.seat() == g.actor.seat())) return false;
            ClientBubbles.remove(g.actor.id());
            return true;
        });
        for (Actor a : msg.actors()) {
            if (a.seat() >= 4) continue;
            Guest g = GUESTS.get(a.id());
            if (g == null || !g.table.equals(msg.table()) || !g.actor.uuid().equals(a.uuid())) {
                ClientBubbles.remove(a.id());
                g = new Guest(msg, a);
                GUESTS.put(a.id(),g);
            }
            g.act(a);
        }
    }

    static Actor at(BlockPos table, long session, int seat) {
        for (var g : GUESTS.values()) {
            if (g.table.equals(table) && g.session == session && g.actor.seat() == seat) return g.actor;
        }
        return null;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        var mc = Minecraft.getInstance();
        if (event.phase != TickEvent.Phase.END || mc.level == null || mc.isPaused()) return;
        tick++;
        var it = GUESTS.values().iterator();
        while (it.hasNext()) {
            Guest g = it.next();
            Actor a = g.actor;
            var entity = mc.level.getEntity(a.id());
            if (tick-g.seen > 100 || (entity == null && tick-g.seen > 8)
                    || (entity != null && (!entity.isAlive() || !entity.getUUID().equals(a.uuid())))) {
                ClientBubbles.remove(a.id());
                it.remove();
                continue;
            }
            if (entity == null || g.speech == null || tick < g.speakAt) continue;
            String text = g.speech;
            g.speech = null;
            if (mode != Mode.FULL) continue;
            if (DevAutoShot.GUEST_SCAN) MahjongMod.LOG.info("[mahjong] guest-test {} {} {}", a.seat(),g.speechCue,text);
            ClientBubbles.push(g.table, a.id(), a.maid() ? 0 : 1, text);
            var sound = a.maid() ? SoundEvents.NOTE_BLOCK_CHIME.value() : switch (g.speechCue) {
                case WIN, PONG, KONG, PRAISE, AGAIN -> SoundEvents.VILLAGER_YES;
                case TEASE, STALEMATE -> SoundEvents.VILLAGER_NO;
                default -> SoundEvents.VILLAGER_AMBIENT;
            };
            mc.level.playLocalSound(entity.getX(), entity.getEyeY(), entity.getZ(), sound,
                    SoundSource.NEUTRAL, a.maid() ? .28f : .42f, a.maid() ? 1.32f : 1f, false);
        }
    }

    /** 可选 TLM 层只在对应实体正被绘制时应用，在同一帧归还共享的模型。 */
    public static boolean hasArmAction(LivingEntity e) {
        Guest g = GUESTS.get(e.getId());
        return mode != Mode.OFF && g != null && g.actor.uuid().equals(e.getUUID())
                && g.cue != Cue.REST && tick - g.start < g.cue.duration;
    }

    public static SeatMotion.Arms arms(LivingEntity entity) {
        Guest g = GUESTS.get(entity.getId());
        return g != null && DRAWING.containsKey(entity) ? g.arms : null;
    }

    public static void restoreAfterDrawing(LivingEntity entity, Runnable restore) {
        Guest g = GUESTS.get(entity.getId());
        if (g != null) {
            if (DevAutoShot.GUEST_SCAN && !maidArmsSeen) {
                MahjongMod.LOG.info("[mahjong] guest-test TLM arm pose applied: {}",g.cue);
                maidArmsSeen = true;
            }
            g.restore = restore;
        }
    }

    private record Saved(float body, float oldBody, float head, float oldHead, float pitch, float oldPitch) {}
    private static final Map<LivingEntity, Saved> DRAWING = new java.util.IdentityHashMap<>();

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void before(RenderLivingEvent.Pre<?,?> event) {
        if (GUESTS.isEmpty() || mode == Mode.OFF) return;
        var e = event.getEntity();
        Guest g = GUESTS.get(e.getId());
        if (g == null || !e.getUUID().equals(g.actor.uuid()) || DRAWING.containsKey(e)) return;
        var p = g.pose(tick + event.getPartialTick());
        DRAWING.put(e, new Saved(e.yBodyRot,e.yBodyRotO,e.yHeadRot,e.yHeadRotO,e.getXRot(),e.xRotO));
        g.arms = SeatMotion.arms(g.cue, tick + event.getPartialTick() - g.start);
        if (e instanceof net.minecraft.world.entity.npc.Villager && g.arms.folded() != 0
                && event.getRenderer().getModel() instanceof net.minecraft.client.model.VillagerModel<?> model
                && model.root().hasChild("arms")) {
            var arms = model.root().getChild("arms");
            float x = arms.xRot, y = arms.y, z = arms.z;
            double angle = g.arms.folded();
            arms.xRot += (float)Math.toRadians(angle);
            arms.y += (float)(angle*.065);
            arms.z += (float)(angle*.055);
            g.restore = () -> { arms.xRot = x; arms.y = y; arms.z = z; };
        }
        float yaw = ArmRig.seatYaw(g.actor.seat());
        e.yBodyRotO = e.yBodyRot = yaw + (float)p.yaw()*.24f;
        e.yHeadRotO = e.yHeadRot = yaw + (float)p.yaw();
        e.setXRot((float)(p.pitch()-p.lean()*.5));
        e.xRotO = e.getXRot();
        var m = event.getPoseStack();
        m.pushPose();
        m.translate(0,p.lift(),0);
        m.mulPose(Axis.YP.rotationDegrees(-yaw));
        m.mulPose(Axis.XP.rotationDegrees((float)p.lean()));
        m.mulPose(Axis.ZP.rotationDegrees((float)p.tilt()));
        m.mulPose(Axis.YP.rotationDegrees(yaw));
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void after(RenderLivingEvent.Post<?,?> event) {
        var e = event.getEntity();
        Saved s = DRAWING.remove(e);
        if (s == null) return;
        Guest guest = GUESTS.get(e.getId());
        if (guest != null && guest.restore != null) {
            guest.restore.run();
            guest.restore = null;
        }
        event.getPoseStack().popPose();
        e.yBodyRot = s.body; e.yBodyRotO = s.oldBody;
        e.yHeadRot = s.head; e.yHeadRotO = s.oldHead;
        e.setXRot(s.pitch); e.xRotO = s.oldPitch;
    }

    static void clear() {
        GUESTS.clear();
        DRAWING.clear();
    }
    private TableGuests() {}
}
