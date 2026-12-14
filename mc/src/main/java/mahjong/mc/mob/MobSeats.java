package mahjong.mc.mob;

import mahjong.mc.block.TableBlock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import mahjong.core.Seat;
import mahjong.game.Table;
import mahjong.game.TableDriver;
import mahjong.mc.MahjongMod;
import mahjong.mc.anim.ArmRig;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.ViewSeat;
import mahjong.mc.registry.ModBlocks;
import mahjong.mc.server.ServerTables;

/**
 * G：把**原版村民**和 **Touhou Little Maid 的女仆**请到牌桌空位上。
 *
 * <h2>它们不是"新的人机"</h2>
 *
 * <p>人机逻辑仍然是 {@code Table.prepareSeats()} 补出来的 bot。这个类只负责给 bot
 * 找一张"看得见的脸"：生物走到座位锚点、站定、被冻住，牌局由原来的 AI 代打。
 * 所以 {@code TableDriver} / {@code Ledger} / 规则层一行都不用改。</p>
 *
 * <h2>为什么女仆不需要 TLM 的编译依赖</h2>
 *
 * <p>{@code EntityMaid} 继承 {@code TamableAnimal}，它的 {@code MaidPathNavigation}
 * 又继承 {@code GroundPathNavigation}。我们只需要 MC 原版的 {@code Mob.getNavigation()}
 * 和 {@code TamableAnimal.setInSittingPose()}，再按注册名 {@code touhou_little_maid:maid}
 * 识别女仆即可。没有装 TLM 时，这段代码只会看到村民；装了 TLM 时，女仆按同一套逻辑走。
 * 这样 jar 不会因为缺少 TLM 而加载失败。</p>
 *
 * <h2>触发与边界</h2>
 *
 * <ul>
 *   <li>只在牌桌 {@code WAITING}、有真人、且筹备期剩余 ≤ 10 秒时开始找生物；</li>
 *   <li>只补空座 / bot 座；真人坐的座位永远不碰；</li>
 *   <li>真人半路坐下 → 立刻释放该座位的生物；拆桌 / 关桌 / 停服 → 释放或保留标记；</li>
 *   <li>不传送（除了到座位后的最后一格对齐），走 {@code PathNavigation}；</li>
 *   <li>生物身上写 {@code mahjong:seat} 持久标记，重启后按标记重新绑定。</li>
 * </ul>
 *
 * <p>开关：{@code -Dmahjong.mobSeats=off}（默认开）。半径 / 速度：
 * {@code -Dmahjong.mobRadius=16}、{@code -Dmahjong.mobSpeed=0.6}。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MobSeats {

    /** 筹备期最后多少 tick 开始请人。10 秒。 */
    private static final int FINAL_TICKS = 10 * 20;
    /** 路径重算间隔（tick）。 */
    private static final int PATH_REFRESH = 10;
    /** 连续找不到路多久后放弃（tick）。 */
    private static final int PATH_FAIL_LIMIT = 15 * 20;
    /** 到座后被人推开的容差（格）。 */
    private static final double STRAY_D2 = 1.0;
    /** 到座后连续被推开多少次后释放。 */
    private static final int STRAY_LIMIT = 40;
    /** 进入这个距离就算到了（格²，√2.25 = 1.5 格）。 */
    private static final double ARRIVE_D2 = 2.25;

    /** 实体身上的标记键。 */
    private static final String MARKER = "mahjong:seat";

    private static final boolean ENABLED = boolProp("mahjong.mobSeats", true);
    private static final int RADIUS = intProp("mahjong.mobRadius", 16, 4, 48);
    private static final double SPEED = doubleProp("mahjong.mobSpeed", 0.6, 0.2, 1.5);

    /** 一张桌子的座位 → 生物。 */
    private static final Map<ServerTables.TableRef, Map<Seat, Binding>> BOUND = new HashMap<>();
    /** UUID → 绑定，抢座 / 释放时查。 */
    private static final Map<UUID, Binding> BY_UUID = new HashMap<>();
    /** 从 NBT 恢复出来、还没等到桌子 tick 的标记。 */
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    static {
        MahjongMod.LOG.info("[mahjong] mobSeats={} radius={} speed={} finalWindow={}s",
                ENABLED ? "on" : "off", RADIUS, SPEED, FINAL_TICKS / 20);
    }

    private MobSeats() {
    }

    // ==================================================================
    // 每张桌子一次 tick
    // ==================================================================

    /**
     * 由 {@code ServerTables.onLevelTick} 在 {@code d.tick(now)} 之后调用。
     *
     * <p>此时实体已经 tick 完、牌局也已经推进完，所以这里设的导航不会被同 tick 的
     * EntityMaid / Villager AI 覆盖；下一 tick 它们再想改，我们下一 tick 又会设回来。</p>
     */
    public static void tick(ServerLevel level, ServerTables.TableRef key, Table table,
                            TableDriver driver, long now) {
        if (!ENABLED) {
            releaseLoaded(level, key, "mobSeats=off");
            return;
        }
        if (table == null || table.phase() == Table.Phase.CLOSED || table.humanCount() < 1) {
            releaseLoaded(level, key, "桌子关闭");
            return;
        }

        // 1) 先释放"座位已经不是人机"的绑定（真人半路坐进来 / 队列顶掉 bot）
        Map<Seat, Binding> bySeat = BOUND.get(key);
        if (bySeat != null && !bySeat.isEmpty()) {
            for (Binding binding : new ArrayList<>(bySeat.values())) {
                Table.Player player = table.player(binding.seat);
                if (player != null && player.human) {
                    release(level, binding, "座位被真人坐下");
                    continue;
                }
                drive(level, binding, now);
            }
        }

        // 2) 重启/区块重新加载出来的标记：先绑定，再补位
        resolvePending(level, key, table, now);

        // 3) 只在筹备期最后 10 秒找新人
        if (table.phase() == Table.Phase.WAITING) {
            long remaining = driver.lobbyRemaining(now);
            if (remaining >= 0 && remaining <= FINAL_TICKS) {
                stageFreeSeats(level, key, table, now);
            }
        }
    }

    /** 拆桌 / 桌子被移除：把这张桌子的绑定全部释放。 */
    public static void releaseTable(ServerLevel level, ServerTables.TableRef key) {
        releaseLoaded(level, key, "桌子被拆");
    }

    /**
     * 这张桌子当前在座的生物（座位 → 实体）。
     *
     * <p>给“出牌时说话”用：只返回实体还在、还活着的绑定；区块卸载时返回空，
     * 调用方不需要自己查 BOUND。</p>
     */
    public static Map<Seat, Mob> boundMobs(ServerLevel level, ServerTables.TableRef key) {
        Map<Seat, Binding> bySeat = BOUND.get(key);
        if (bySeat == null || bySeat.isEmpty()) {
            return Map.of();
        }
        Map<Seat, Mob> out = new java.util.EnumMap<>(Seat.class);
        for (Map.Entry<Seat, Binding> entry : bySeat.entrySet()) {
            if (!entry.getValue().arrived) continue;
            Entity entity = level.getEntity(entry.getValue().uuid);
            if (entity instanceof Mob mob && !mob.isRemoved() && !mob.isDeadOrDying()) {
                out.put(entry.getKey(), mob);
            }
        }
        return out;
    }

    /** 停服：不释放生物（标记和实体一起存档，下次开服重新绑定）。 */
    public static void onServerStopping() {
        BOUND.clear();
        BY_UUID.clear();
        PENDING.clear();
    }

    // ==================================================================
    // 找人 / 补座
    // ==================================================================

    private static void stageFreeSeats(ServerLevel level, ServerTables.TableRef key, Table table, long now) {
        Map<Seat, Binding> bySeat = BOUND.get(key);
        List<Seat> free = new ArrayList<>(4);
        for (Seat seat : Seat.values()) {
            if (bySeat != null && bySeat.containsKey(seat)) {
                continue;
            }
            Table.Player player = table.player(seat);
            if (player != null && player.human) {
                continue;
            }
            if (!canStand(level, key, seat)) {
                continue;
            }
            free.add(seat);
        }
        if (free.isEmpty()) {
            return;
        }

        List<LivingEntity> candidates = findCandidates(level, key);
        // 先按"自己这一侧"配对，再退到最近空座；不是按 Seat 枚举顺序硬塞。
        // 牌桌已在 TableBlock 里声明为 BLOCKED，跨侧时 pathfinder 会绕桌走。
        Set<Seat> taken = new java.util.HashSet<>();
        double half = TableBlock.sizeAt(level, key.pos()).half;
        double cx = key.pos().getX() + half;
        double cz = key.pos().getZ() + half;
        for (LivingEntity candidate : candidates) {
            // 先补"自己这一侧"的空座；这一侧被真人占了（比如玩家坐在东家、女仆
            // 也都跟在他东边），再退到最近的空座。牌桌本身已声明为 BLOCKED 寻路，
            // 所以跨侧时 pathfinder 会绕桌走，而不是从桌面上穿过去卡在桌角。
            Seat side = Seat.of(ViewSeat.of(candidate.getX() - cx, candidate.getZ() - cz));
            Seat best = null;
            if (free.contains(side) && !taken.contains(side)) {
                best = side;
            } else {
                double bestD = Double.MAX_VALUE;
                for (Seat seat : free) {
                    if (taken.contains(seat)) {
                        continue;
                    }
                    double[] anchor = anchor(level, key, seat);
                    double d = candidate.distanceToSqr(anchor[0], anchor[1], anchor[2]);
                    if (d < bestD) {
                        best = seat;
                        bestD = d;
                    }
                }
            }
            if (best != null && stage(level, key, best, candidate, now)) {
                taken.add(best);
            }
        }
    }

    private static List<LivingEntity> findCandidates(ServerLevel level, ServerTables.TableRef key) {
        double half = TableBlock.sizeAt(level, key.pos()).half;
        double cx = key.pos().getX() + half;
        double cy = key.pos().getY();
        double cz = key.pos().getZ() + half;
        AABB box = new AABB(cx - RADIUS, cy - 8.0, cz - RADIUS,
                cx + RADIUS, cy + 8.0, cz + RADIUS);
        List<LivingEntity> list = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class, box));
        list.removeIf(e -> !eligible(e) || BY_UUID.containsKey(e.getUUID())
                || PENDING.containsKey(e.getUUID()));
        list.sort(Comparator
                .comparingDouble((LivingEntity e) -> e.distanceToSqr(cx, cy, cz))
                .thenComparing(e -> e.getUUID().toString()));
        return list;
    }

    private static boolean eligible(LivingEntity entity) {
        if (entity == null || entity.isRemoved() || entity.isDeadOrDying()
                || entity instanceof Player || entity.isSpectator()) {
            return false;
        }
        if (entity.isPassenger() || entity.isSleeping()) {
            return false;
        }
        if (!(entity instanceof Mob mob)) {
            return false;
        }
        if (mob.isLeashed() || mob.isNoAi()) {
            return false;                       // 被拴住 / 被命令定住的生物不请
        }
        if (entity.getPersistentData().contains(MARKER)) {
            return false;                       // 已经由 onEntityJoin 接管
        }
        if (entity instanceof Villager villager) {
            return !villager.isBaby() && !villager.isTrading();
        }
        // 女仆只有在 TLM 工作模式 = 「打麻将」时才参与；没装 TLM / 没切模式都不抓。
        return isMaid(entity) && MaidTaskBridge.get().isMahjongTask(entity);
    }

    /**
     * TLM 女仆识别。
     *
     * <p>优先看注册名（{@code touhou_little_maid:maid}），再用类名兜底；两者都不需要
     * 在编译期引用 TLM 的类。</p>
     */
    private static boolean isMaid(LivingEntity entity) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
        if (id != null && "touhou_little_maid".equals(id.getNamespace())
                && "maid".equals(id.getPath())) {
            return true;
        }
        return "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid"
                .equals(entity.getClass().getName());
    }

    private static boolean stage(ServerLevel level, ServerTables.TableRef key, Seat seat,
                                 LivingEntity entity, long now) {
        if (!(entity instanceof Mob mob)) {
            return false;
        }
        if (!canStand(level, key, seat)) {
            return false;
        }
        boolean origNoAi = mob.isNoAi();
        boolean origInvulnerable = mob.isInvulnerable();

        // 让女仆从坐姿里站起来；村民没有这个方法，instanceof 保护。
        if (mob instanceof TamableAnimal tamable) {
            tamable.setInSittingPose(false);
        }
        mob.setNoAi(false);
        mob.setInvulnerable(true);
        mob.setPersistenceRequired();
        mob.setTarget(null);
        resetBrain(level, mob);
        mob.getNavigation().stop();
        mob.setDeltaMovement(0, 0, 0);

        double[] anchor = anchor(level, key, seat);
        Binding binding = new Binding(key, seat, mob.getUUID(), origNoAi, origInvulnerable,
                anchor[0], anchor[1], anchor[2], now);
        BOUND.computeIfAbsent(key, k -> new HashMap<>()).put(seat, binding);
        BY_UUID.put(mob.getUUID(), binding);
        writeMarker(mob, binding, false);
        MahjongMod.LOG.info("[mahjong] {} 走向 {} 桌 {} 座（半径 {}，速度 {}）",
                nameOf(mob), key.pos().toShortString(), seat, RADIUS, SPEED);
        return true;
    }

    // ==================================================================
    // 路径 / 到座
    // ==================================================================

    private static void drive(ServerLevel level, Binding binding, long now) {
        Entity entity = level.getEntity(binding.uuid);
        if (entity == null) {
            return;                              // 区块卸载：保留绑定，等 EntityJoin 回来
        }
        if (!(entity instanceof Mob mob)) {
            release(level, binding, "实体类型变了");
            return;
        }
        if (mob.isRemoved() || mob.isDeadOrDying()) {
            release(level, binding, "生物已消失");
            return;
        }
        if (mob.isPassenger() || mob.isLeashed() || mob.isSleeping()
                || (mob instanceof Villager villager && villager.isTrading())) {
            release(level, binding, "生物被拴/骑/交易/睡觉");
            return;
        }
        if (!(mob instanceof Villager) && !isMaid(mob)) {
            release(level, binding, "不再是女仆/村民");
            return;
        }
        // 绑定期间玩家把工作模式切走（战斗/农场等）→ 立刻释放，不再占座。
        if (!(mob instanceof Villager) && !MaidTaskBridge.get().isMahjongTask(mob)) {
            release(level, binding, "女仆工作模式不是打麻将");
            return;
        }

        if (binding.arrived) {
            keepAtSeat(binding, mob);
            return;
        }
        if (mob.distanceToSqr(binding.ax, binding.ay, binding.az) <= ARRIVE_D2) {
            arrive(binding, mob);
            return;
        }

        // 用原版 brain 的 MoveToTargetSink：女仆和村民都会认这个记忆。
        // 以前这里只调 getNavigation().moveTo()，结果每 tick 被 MoveToTargetSink 的
        // stop() 打断（实测 20 秒只挪了 0.8 格）。
        Brain<?> brain = mob.getBrain();
        brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
        brain.setMemory(MemoryModuleType.WALK_TARGET,
                new WalkTarget(BlockPos.containing(binding.ax, binding.ay, binding.az),
                        (float) SPEED, 0));

        if (now < binding.nextPathAt) {
            return;
        }
        binding.nextPathAt = now + PATH_REFRESH;

        PathNavigation navigation = mob.getNavigation();
        boolean ok = true;
        // 兜底：MoveToTargetSink 还没接手时也先给 nav 一条路；下一 tick 它会按
        // WALK_TARGET 自己重建。true/false 只用来算"连续找不到路"。
        if (navigation.isDone()) {
            ok = navigation.moveTo(binding.ax, binding.ay, binding.az, SPEED);
        }
        if (!ok || navigation.isStuck()) {
            binding.failTicks += PATH_REFRESH;
        } else {
            binding.failTicks = 0;
        }
        if (binding.failTicks > PATH_FAIL_LIMIT) {
            release(level, binding, "寻路失败 / 卡住 " + (PATH_FAIL_LIMIT / 20) + " 秒");
            return;
        }

    }

    /** 到座之后：被推走就拉回来；连续被推太多次就放弃。 */
    private static void keepAtSeat(Binding binding, Mob mob) {
        if (!mob.isNoAi()) {
            mob.setNoAi(true);
            mob.getNavigation().stop();
        }
        if (!mob.isInvulnerable()) {
            mob.setInvulnerable(true);
        }
        if (mob instanceof TamableAnimal tamable && tamable.isInSittingPose()) {
            tamable.setInSittingPose(false);
        }
        double d2 = mob.distanceToSqr(binding.ax, binding.ay, binding.az);
        if (d2 <= STRAY_D2) {
            binding.strayTicks = 0;
            return;
        }
        mob.teleportTo(binding.ax, binding.ay, binding.az);
        mob.setDeltaMovement(0, 0, 0);
        if (++binding.strayTicks > STRAY_LIMIT) {
            release(mob.level() instanceof ServerLevel level ? level : null, binding, "一直被推离座位");
        }
    }

    private static void arrive(Binding binding, Mob mob) {
        binding.arrived = true;
        binding.strayTicks = 0;
        if (mob.level() instanceof ServerLevel level) {
            resetBrain(level, mob);
        } else {
            clearBrain(mob);
        }
        mob.getNavigation().stop();
        mob.setDeltaMovement(0, 0, 0);
        mob.teleportTo(binding.ax, binding.ay, binding.az);
        float yaw = ArmRig.seatYaw(binding.seat.index());
        mob.setYRot(yaw);
        mob.setYHeadRot(yaw);
        mob.setXRot(0);
        mob.setNoAi(true);
        mob.setInvulnerable(true);
        mob.setPersistenceRequired();
        if (mob instanceof TamableAnimal tamable) {
            tamable.setInSittingPose(false);
        }
        writeMarker(mob, binding, true);
        MobChat.arrived(binding.table, mob.getUUID());
        MahjongMod.LOG.info("[mahjong] {} 已到 {} 桌 {} 座",
                nameOf(mob), binding.table.pos().toShortString(), binding.seat);
    }

    private static void clearBrain(Mob mob) {
        Brain<?> brain = mob.getBrain();
        brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        brain.eraseMemory(MemoryModuleType.PATH);
        brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
    }

    /**
     * 比 {@link #clearBrain} 多一步 {@code stopAll}：把正在跑的
     * {@code MoveToTargetSink} / 女仆跟随 / 村民工作行为停掉。
     *
     * <p>只清记忆不够：一个已经在跑的行为仍然握着一条 path，会在下一拍把
     * 我们刚设的导航覆盖掉。入座前停一次，之后统一用 WALK_TARGET 让它自己重新起步。</p>
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void resetBrain(ServerLevel level, Mob mob) {
        Brain brain = mob.getBrain();
        brain.stopAll(level, mob);
        clearBrain(mob);
    }

    // ==================================================================
    // 释放
    // ==================================================================

    private static void release(ServerLevel level, Binding binding, String reason) {
        Map<Seat, Binding> bySeat = BOUND.get(binding.table);
        if (bySeat != null && bySeat.get(binding.seat) == binding) {
            bySeat.remove(binding.seat);
            if (bySeat.isEmpty()) {
                BOUND.remove(binding.table);
            }
        }
        BY_UUID.remove(binding.uuid);
        PENDING.remove(binding.uuid);
        Entity entity = level == null ? null : level.getEntity(binding.uuid);
        if (entity instanceof LivingEntity living) {
            releaseEntity(living, binding.origNoAi, binding.origInvulnerable);
            MahjongMod.LOG.info("[mahjong] {} 离开 {} 桌 {} 座：{}",
                    nameOf(living), binding.table.pos().toShortString(), binding.seat, reason);
        }
    }

    /**
     * 把一个还没绑定的持久标记恢复掉（例如桌子已经不在、座位已经被真人占了）。
     */
    private static void releaseMarker(LivingEntity entity, Pending pending, String reason) {
        releaseEntity(entity, pending.origNoAi, pending.origInvulnerable);
        PENDING.remove(entity.getUUID());
        MahjongMod.LOG.info("[mahjong] {} 释放旧标记：{}", nameOf(entity), reason);
    }

    private static void releaseEntity(LivingEntity entity, boolean origNoAi, boolean origInvulnerable) {
        if (entity instanceof Mob mob) {
            if (mob.level() instanceof ServerLevel level) {
                resetBrain(level, mob);
            } else {
                clearBrain(mob);
            }
            mob.getNavigation().stop();
            mob.setNoAi(origNoAi);
            mob.setInvulnerable(origInvulnerable);
            mob.setTarget(null);
            mob.setDeltaMovement(0, 0, 0);
            if (mob instanceof TamableAnimal tamable) {
                tamable.setInSittingPose(false);
            }
        } else {
            entity.setInvulnerable(origInvulnerable);
        }
        entity.getPersistentData().remove(MARKER);
    }

    private static void releaseLoaded(ServerLevel level, ServerTables.TableRef key, String reason) {
        Map<Seat, Binding> bySeat = BOUND.remove(key);
        if (bySeat != null) {
            for (Binding binding : bySeat.values()) {
                BY_UUID.remove(binding.uuid);
                Entity entity = level.getEntity(binding.uuid);
                if (entity instanceof LivingEntity living) {
                    releaseEntity(living, binding.origNoAi, binding.origInvulnerable);
                    MahjongMod.LOG.info("[mahjong] {} 离开 {} 桌 {} 座：{}",
                            nameOf(living), key.pos().toShortString(), binding.seat, reason);
                }
                // 没加载的实体保留 marker；等它加载时 onEntityJoin 发现桌子不在了会释放。
            }
        }
        Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Pending> entry = it.next();
            if (!entry.getValue().table.equals(key)) {
                continue;
            }
            it.remove();
            Entity entity = level.getEntity(entry.getKey());
            if (entity instanceof LivingEntity living) {
                releaseEntity(living, entry.getValue().origNoAi, entry.getValue().origInvulnerable);
            }
        }
    }

    // ==================================================================
    // 重启 / 区块重新加载
    // ==================================================================

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof LivingEntity entity)) {
            return;
        }
        CompoundTag tag = entity.getPersistentData().getCompound(MARKER);
        if (tag.isEmpty()) {
            return;
        }
        if (BY_UUID.containsKey(entity.getUUID())) {
            return;
        }
        Pending pending = parseMarker(tag, entity);
        if (pending == null) {
            entity.getPersistentData().remove(MARKER);
            return;
        }
        if (!ENABLED) {
            releaseMarker(entity, pending, "mobSeats=off");
            return;
        }
        if (!pending.table.dimension().equals(level.dimension())) {
            releaseMarker(entity, pending, "标记维度不一致");
            return;
        }
        Table table = ServerTables.table(level, pending.table.pos());
        if (table == null) {
            if (level.getBlockState(pending.table.pos()).is(ModBlocks.TABLE.get())) {
                PENDING.put(entity.getUUID(), pending);       // BE 还没注册，等 tick
            } else {
                releaseMarker(entity, pending, "桌子不在了");
            }
            return;
        }
        if (table.phase() == Table.Phase.CLOSED || table.humanCount() < 1) {
            releaseMarker(entity, pending, "桌子已关闭");
            return;
        }
        Table.Player player = table.player(pending.seat);
        if (player != null && player.human) {
            releaseMarker(entity, pending, "座位已经是真人");
            return;
        }
        if (player == null && table.phase() != Table.Phase.WAITING) {
            releaseMarker(entity, pending, "座位空着且不在筹备期");
            return;
        }
        PENDING.put(entity.getUUID(), pending);
    }

    private static void resolvePending(ServerLevel level, ServerTables.TableRef key, Table table, long now) {
        if (PENDING.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Pending> entry = it.next();
            Pending pending = entry.getValue();
            if (!pending.table.equals(key)) {
                continue;
            }
            Entity entity = level.getEntity(entry.getKey());
            if (entity == null) {
                // 区块还没加载：留着，等 EntityJoin 或下一次 tick。
                if (now - pending.joinedAt > 20 * 60
                        && !level.getBlockState(pending.table.pos()).is(ModBlocks.TABLE.get())) {
                    it.remove();                           // 桌子已经没了，实体也没加载：标记留给下次 join 释放
                }
                continue;
            }
            if (!(entity instanceof LivingEntity living)) {
                it.remove();
                continue;
            }
            Table.Player player = table.player(pending.seat);
            if (table.phase() == Table.Phase.CLOSED || table.humanCount() < 1) {
                it.remove();
                releaseMarker(living, pending, "桌子已关闭");
                continue;
            }
            if (player != null && player.human) {
                it.remove();
                releaseMarker(living, pending, "座位已经是真人");
                continue;
            }
            if (player == null && table.phase() != Table.Phase.WAITING) {
                it.remove();
                releaseMarker(living, pending, "座位空着且不在筹备期");
                continue;
            }
            it.remove();
            if (BY_UUID.containsKey(living.getUUID())) {
                continue;
            }
            double[] anchor = anchor(level, key, pending.seat);
            Binding binding = new Binding(key, pending.seat, living.getUUID(),
                    pending.origNoAi, pending.origInvulnerable,
                    anchor[0], anchor[1], anchor[2], now);
            binding.arrived = pending.arrived;
            BOUND.computeIfAbsent(key, k -> new HashMap<>()).put(pending.seat, binding);
            BY_UUID.put(living.getUUID(), binding);
            writeMarker(living, binding, pending.arrived);
            MahjongMod.LOG.info("[mahjong] {} 从存档回到 {} 桌 {} 座（{}）",
                    nameOf(living), key.pos().toShortString(), pending.seat,
                    pending.arrived ? "已就座" : "继续寻路");
            if (!pending.arrived) {
                drive(level, binding, now);
            }
        }
    }

    // ==================================================================
    // NBT 标记
    // ==================================================================

    private static void writeMarker(LivingEntity entity, Binding binding, boolean arrived) {
        CompoundTag tag = new CompoundTag();
        tag.putString("dim", binding.table.dimension().location().toString());
        tag.putInt("x", binding.table.pos().getX());
        tag.putInt("y", binding.table.pos().getY());
        tag.putInt("z", binding.table.pos().getZ());
        tag.putInt("seat", binding.seat.ordinal());
        tag.putBoolean("arrived", arrived);
        tag.putBoolean("origNoAi", binding.origNoAi);
        tag.putBoolean("origInvulnerable", binding.origInvulnerable);
        entity.getPersistentData().put(MARKER, tag);
    }

    @Nullable
    private static Pending parseMarker(CompoundTag tag, LivingEntity entity) {
        ResourceLocation dimId = ResourceLocation.tryParse(tag.getString("dim"));
        if (dimId == null) {
            return null;
        }
        int seat = tag.getInt("seat");
        if (seat < 0 || seat >= Seat.values().length) {
            return null;
        }
        ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, dimId);
        ServerTables.TableRef key = new ServerTables.TableRef(dimension,
                new BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")));
        // 崩溃窗口：已经 setNoAi(true) 但还没写完 arrived=true 的实体，按"已就座"恢复。
        boolean arrived = (tag.contains("arrived") && tag.getBoolean("arrived"))
                || (entity instanceof Mob mob && mob.isNoAi());
        return new Pending(key, Seat.values()[seat], arrived,
                tag.getBoolean("origNoAi"), tag.getBoolean("origInvulnerable"),
                entity.level().getGameTime());
    }

    // ==================================================================
    // 几何 / 工具
    // ==================================================================

    /**
     * 座位锚点（世界坐标，脚底高度）。和玩家坐下时 {@code lockSeats} 用的是同一套
     * {@link TableGeom#seatAnchor(int)} / 桌子对应的中心偏移。
     */
    private static double[] anchor(ServerLevel level, ServerTables.TableRef key, Seat seat) {
        var size = TableBlock.sizeAt(level, key.pos());
        double[] a = size.seat(seat.index());
        double cx = key.pos().getX() + size.half;
        double cz = key.pos().getZ() + size.half;
        return new double[]{cx + a[0], key.pos().getY(), cz + a[1]};
    }

    /**
     * 这个座位前有没有站人的地方：脚和头是空的、脚下有碰撞、不是水。
     */
    private static boolean canStand(ServerLevel level, ServerTables.TableRef key, Seat seat) {
        var size = TableBlock.sizeAt(level, key.pos());
        double[] a = size.seat(seat.index());
        BlockPos foot = BlockPos.containing(key.pos().getX() + size.half + a[0],
                key.pos().getY(), key.pos().getZ() + size.half + a[1]);
        if (!level.getFluidState(foot).isEmpty() || !level.getFluidState(foot.above()).isEmpty()) {
            return false;
        }
        return level.getBlockState(foot).getCollisionShape(level, foot).isEmpty()
                && level.getBlockState(foot.above()).getCollisionShape(level, foot.above()).isEmpty()
                && !level.getBlockState(foot.below()).getCollisionShape(level, foot.below()).isEmpty();
    }

    private static String nameOf(LivingEntity entity) {
        String type = isMaid(entity) ? "女仆" : (entity instanceof Villager ? "村民" : "生物");
        return type + "「" + entity.getName().getString() + "」";
    }

    private static boolean boolProp(String key, boolean fallback) {
        String raw = System.getProperty(key);
        if (raw == null) {
            return fallback;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "off", "false", "0", "none", "no" -> false;
            default -> true;
        };
    }

    private static int intProp(String key, int fallback, int min, int max) {
        try {
            int value = Integer.parseInt(System.getProperty(key, Integer.toString(fallback)).trim());
            return Math.max(min, Math.min(max, value));
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static double doubleProp(String key, double fallback, double min, double max) {
        try {
            double value = Double.parseDouble(System.getProperty(key, Double.toString(fallback)).trim());
            return Math.max(min, Math.min(max, value));
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    // ==================================================================
    // 数据
    // ==================================================================

    private record Pending(ServerTables.TableRef table, Seat seat, boolean arrived,
                           boolean origNoAi, boolean origInvulnerable, long joinedAt) {
    }

    /**
     * 一只生物的当前绑定。
     *
     * <p>{@code arrived=false} = 还在路上；{@code true} = 已经站定、AI 被冻住。</p>
     */
    private static final class Binding {
        final ServerTables.TableRef table;
        final Seat seat;
        final UUID uuid;
        final boolean origNoAi;
        final boolean origInvulnerable;
        final double ax;
        final double ay;
        final double az;
        boolean arrived;
        long nextPathAt;
        int failTicks;
        int strayTicks;

        Binding(ServerTables.TableRef table, Seat seat, UUID uuid,
                boolean origNoAi, boolean origInvulnerable,
                double ax, double ay, double az, long now) {
            this.table = table;
            this.seat = seat;
            this.uuid = uuid;
            this.origNoAi = origNoAi;
            this.origInvulnerable = origInvulnerable;
            this.ax = ax;
            this.ay = ay;
            this.az = az;
            this.nextPathAt = now;
        }
    }

    // ==================================================================
    // 开发验收（DevMobSeats 用）
    // ==================================================================

    /** 当前这张桌绑定了几只生物（用于 .mob-test 报告）。 */
    public static int devBound(ServerTables.TableRef key) {
        Map<Seat, Binding> map = BOUND.get(key);
        return map == null ? 0 : map.size();
    }

    /** 这只生物现在有没有被绑定到某张桌（门控测试用）。 */
    public static boolean devIsBound(UUID uuid) {
        return uuid != null && BY_UUID.containsKey(uuid);
    }

    /** 当前这张桌已经站定的生物数。 */
    public static int devArrived(ServerTables.TableRef key) {
        Map<Seat, Binding> map = BOUND.get(key);
        if (map == null) {
            return 0;
        }
        int n = 0;
        for (Binding binding : map.values()) {
            if (binding.arrived) {
                n++;
            }
        }
        return n;
    }

    /** 当前绑定的一行摘要（座位 / 类型 / 是否到座 / 距离）。 */
    public static String devStatus(ServerTables.TableRef key, ServerLevel level) {
        Map<Seat, Binding> map = BOUND.get(key);
        if (map == null || map.isEmpty()) {
            return "none";
        }
        StringBuilder sb = new StringBuilder();
        for (Seat seat : Seat.values()) {
            Binding binding = map.get(seat);
            if (binding == null) {
                continue;
            }
            Entity entity = level.getEntity(binding.uuid);
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(seat).append('=')
                    .append(entity == null ? "unloaded" : nameOf((LivingEntity) entity))
                    .append(binding.arrived ? " arrived" : " walking");
            if (entity != null) {
                sb.append(' ').append(String.format("%.2f",
                        Math.sqrt(entity.distanceToSqr(binding.ax, binding.ay, binding.az))));
                sb.append(" pos=").append(String.format("%.2f/%.2f/%.2f",
                        entity.getX(), entity.getY(), entity.getZ()));
                if (entity instanceof Mob mob) {
                    sb.append(" navDone=").append(mob.getNavigation().isDone())
                            .append(" noAi=").append(mob.isNoAi());
                }
            }
        }
        return sb.toString();
    }

    // ==================================================================
    // 事件
    // ==================================================================

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide) {
            return;
        }
        Binding binding = BY_UUID.remove(entity.getUUID());
        if (binding != null) {
            Map<Seat, Binding> bySeat = BOUND.get(binding.table);
            if (bySeat != null && bySeat.get(binding.seat) == binding) {
                bySeat.remove(binding.seat);
                if (bySeat.isEmpty()) {
                    BOUND.remove(binding.table);
                }
            }
        }
        PENDING.remove(entity.getUUID());
        entity.getPersistentData().remove(MARKER);
    }
}
