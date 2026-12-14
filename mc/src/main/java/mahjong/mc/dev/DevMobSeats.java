package mahjong.mc.dev;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import mahjong.game.Table;
import mahjong.mc.MahjongMod;
import mahjong.mc.mob.MaidTaskBridge;
import mahjong.mc.mob.MobSeats;
import mahjong.mc.server.ServerTables;

/**
 * G 的开发验收钩子：工作目录放 {@code .mob-test}，专用服务端会自己：
 *
 * <ol>
 *   <li>在 y=100 铺一块平台、放一张 4×4 牌桌；</li>
 *   <li>补 1 个假座位（AI 真人）让桌子在 20 秒后开局；</li>
 *   <li>在桌边生成 3 个村民；如果装了 Touhou Little Maid，再生成 1 个女仆；</li>
 *   <li>等到第 30 秒，检查 {@code MobSeats} 的绑定 / 到座数量，写 {@code mob-report.txt} 并停服。</li>
 * </ol>
 *
 * <p>它只验服务端寻路和座位绑定；女仆模型/动画的观感仍要真客户端看。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class DevMobSeats {

    private static final Path FLAG = Path.of(".mob-test");
    private static final Path CROSS_FLAG = Path.of(".mob-test-cross");
    private static final Path RESTORE_FLAG = Path.of(".mob-restore-test");
    /** 负例：女仆保持 idle 任务，应该**不被**请到牌桌。 */
    private static final Path IDLE_MAID_FLAG = Path.of(".mob-test-idle-maid");
    private static final Path REPORT = Path.of("mob-report.txt");
    private static final Path RESTORE_REPORT = Path.of("mob-restore-report.txt");

    private static final BlockPos MASTER = new BlockPos(0, 100, 0);
    private static final int PLATFORM_Y = 99;
    private static final int SETTLE_TICKS = 20 * 30;

    private static boolean armed;
    private static boolean finished;
    private static boolean mobsSpawned;
    private static boolean restoreMode;
    private static long startTick;
    private static ServerLevel level;
    private static ServerTables.TableRef key;
    private static MinecraftServer server;
    private static final List<UUID> spawned = new ArrayList<>();
    /** 本次生成的女仆（门控报告用）；没生成女仆时为 null。 */
    private static UUID maidId;

    private DevMobSeats() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        server = event.getServer();
        level = server.overworld();
        if (Files.exists(RESTORE_FLAG) && !Files.exists(FLAG)) {
            armed = true;
            restoreMode = true;
            key = ServerTables.ref(level, MASTER);
            startTick = level.getGameTime();
            MahjongMod.LOG.info("[mahjong] mob-restore-test 启动：只观察 {} 的恢复结果", MASTER);
            return;
        }
        if (!Files.exists(FLAG)) {
            return;
        }
        armed = true;
        startTick = level.getGameTime();

        // 平台：默认平地世界 y=99 是草方块上表面，牌桌放 y=100 正好踩平。
        // 21×21 足够让四边的座位锚点和待走过来的村民都站在实地上（上一版 13×13 太窄，
        // 有一只村民直接在平台外掉下去了）。
        for (int x = MASTER.getX() - 8; x <= MASTER.getX() + 12; x++) {
            for (int z = MASTER.getZ() - 8; z <= MASTER.getZ() + 12; z++) {
                level.setBlockAndUpdate(new BlockPos(x, PLATFORM_Y, z),
                        Blocks.STONE.defaultBlockState());
            }
        }
        // 测试专用：把桌边 5×5 个区块强制加载，保证三只测试生物都在已加载区块里。
        // 正式桌面由 ServerTables 的 force() 在 RUNNING 时加载；这里是为了让无人服务端的
        // 30 秒测试不被"区块还没加载"干扰。
        for (int cx = -2; cx <= 2; cx++) {
            for (int cz = -2; cz <= 2; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        ServerTables.devPlaceTable(level, MASTER);
        key = ServerTables.ref(level, MASTER);
        var driver = ServerTables.driver(level, MASTER);
        int mock = ServerTables.devMockSeat(level, key, driver, 1, 100);

        MahjongMod.LOG.info("[mahjong] mob-test 已布景：桌子 {}，假座位 {}（TLM={}，生物在第 9 秒生成）",
                MASTER.toShortString(), mock,
                ForgeRegistries.ENTITY_TYPES.containsKey(
                        new ResourceLocation("touhou_little_maid", "maid")));
    }

    private static void spawnMobs() {
        // 东座是假真人；空出来的是南 / 西 / 北。
        // 默认三只生物分别从南/西/北来；放 .mob-test-cross 时全部从东边来，
        // 专门验"这一侧被真人占了，女仆绕桌去补另外三个座"这条兜底路径。
        if (Files.exists(CROSS_FLAG)) {
            spawnVillager(MASTER.getX() + 7.0, MASTER.getZ() + 1.5);
            spawnVillager(MASTER.getX() + 7.0, MASTER.getZ() + 2.0);
            spawnVillager(MASTER.getX() + 7.0, MASTER.getZ() + 3.5);
        } else {
            // 装了 TLM 时，西侧放女仆、南/北放村民；没装时三只都是村民。
            boolean maid = spawnMaidIfLoaded(MASTER.getX() - 3.0, MASTER.getZ() + 2.0); // 西
            spawnVillager(MASTER.getX() + 2.0, MASTER.getZ() + 7.0);                     // 南
            spawnVillager(MASTER.getX() + 2.0, MASTER.getZ() - 3.0);                     // 北
            if (!maid) {
                spawnVillager(MASTER.getX() - 3.0, MASTER.getZ() + 2.0);                 // 西（无 TLM 时）
            }
        }
        for (UUID id : spawned) {
            Entity entity = level.getEntity(id);
            MahjongMod.LOG.info("[mahjong] mob-test 第 9 秒生成 {} -> {}", id,
                    entity == null ? "null" : entity.getType() + "@" + entity.blockPosition().toShortString());
        }
    }

    private static void spawnVillager(double x, double z) {
        Villager villager = EntityType.VILLAGER.create(level);
        if (villager == null) {
            return;
        }
        villager.moveTo(x, MASTER.getY(), z, 0, 0);
        villager.setPersistenceRequired();
        if (level.addFreshEntity(villager)) {
            spawned.add(villager.getUUID());
        }
    }

    private static boolean spawnMaidIfLoaded(double x, double z) {
        ResourceLocation id = new ResourceLocation("touhou_little_maid", "maid");
        // 注意：Forge 的 getValue() 对未注册键会返回默认值（实测是 pig），
        // 不能只判 null；必须先 containsKey。
        if (!ForgeRegistries.ENTITY_TYPES.containsKey(id)) {
            return false;
        }
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(id);
        if (type == null) {
            return false;
        }
        Entity entity = type.create(level);
        if (entity instanceof Mob mob) {
            mob.moveTo(x, MASTER.getY(), z, 0, 0);
            mob.setPersistenceRequired();
            if (level.addFreshEntity(mob)) {
                spawned.add(mob.getUUID());
                maidId = mob.getUUID();
                if (Files.exists(IDLE_MAID_FLAG)) {
                    MahjongMod.LOG.info("[mahjong] mob-test 女仆 {} 保持 idle 任务（门控负例）", maidId);
                } else if (MaidTaskBridge.get().setMahjongTask(mob)) {
                    MahjongMod.LOG.info("[mahjong] mob-test 女仆 {} 已切到打麻将任务", maidId);
                } else {
                    MahjongMod.LOG.warn("[mahjong] mob-test 女仆 {} 切换打麻将任务失败", maidId);
                }
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !armed || finished) {
            return;
        }
        long elapsed = level.getGameTime() - startTick;
        if (restoreMode) {
            if (elapsed < 5 * 20) {
                return;
            }
            finished = true;
            Table table = ServerTables.table(level, MASTER);
            int bound = MobSeats.devBound(key);
            int arrived = MobSeats.devArrived(key);
            List<String> lines = new ArrayList<>();
            lines.add("[mob-restore-test] G · 重启后重新绑定");
            lines.add("table=" + MASTER.toShortString() + " phase="
                    + (table == null ? "null" : table.phase())
                    + " humans=" + (table == null ? -1 : table.humanCount()));
            lines.add("bound=" + bound + " arrived=" + arrived);
            lines.add("status=" + MobSeats.devStatus(key, level));
            lines.add(bound >= 3 && arrived >= 3 ? "RESULT: PASS" : "RESULT: FAIL");
            for (String line : lines) {
                MahjongMod.LOG.info("[mahjong] mob-restore-test | {}", line);
            }
            try {
                Files.write(RESTORE_REPORT, lines, StandardCharsets.UTF_8);
            } catch (Exception ex) {
                MahjongMod.LOG.error("[mahjong] mob-restore-test 写报告失败", ex);
            }
            server.halt(false);
            return;
        }
        // 第 9 秒才生成：离筹备期最后 10 秒只差 1 秒，村民来不及自己逛到别的侧面，
        // 测试才能稳定验证"同侧直达"；正式环境里生物早就在桌边了。
        if (!mobsSpawned && elapsed >= 9 * 20) {
            mobsSpawned = true;
            spawnMobs();
        }
        if (elapsed == 10 * 20) {
            Table table = ServerTables.table(level, MASTER);
            MahjongMod.LOG.info("[mahjong] mob-test 第 10 秒：phase={}，绑定 {}，到座 {}",
                    table == null ? "null" : table.phase(),
                    MobSeats.devBound(key), MobSeats.devArrived(key));
            var all = level.getEntitiesOfClass(Villager.class,
                    new net.minecraft.world.phys.AABB(MASTER).inflate(64.0));
            MahjongMod.LOG.info("[mahjong] mob-test 第 10 秒附近村民 {} 只：{}", all.size(),
                    all.stream().map(v -> v.blockPosition().toShortString()).toList());
        }
        if (elapsed < SETTLE_TICKS) {
            return;
        }

        finished = true;
        Table table = ServerTables.table(level, MASTER);
        int bound = MobSeats.devBound(key);
        int arrived = MobSeats.devArrived(key);
        boolean idleGate = Files.exists(IDLE_MAID_FLAG);
        boolean maidBound = MobSeats.devIsBound(maidId);
        List<String> lines = new ArrayList<>();
        lines.add("[mob-test] G · 女仆/村民寻路入座");
        lines.add("table=" + MASTER.toShortString() + " phase="
                + (table == null ? "null" : table.phase())
                + " humans=" + (table == null ? -1 : table.humanCount()));
        lines.add("spawned=" + spawned.size() + " bound=" + bound + " arrived=" + arrived);
        lines.add("maidTask=" + (maidId == null ? "none" : (idleGate ? "idle" : "mahjong"))
                + " maidBound=" + maidBound);
        lines.add("status=" + MobSeats.devStatus(key, level));
        boolean pass = table != null && table.phase() != Table.Phase.WAITING
                && (idleGate
                // 负例：两只村民应到座；idle 女仆不应被绑定。
                ? bound == 2 && arrived == 2 && !maidBound
                // 正例：女仆 + 两只村民 3/3。
                : bound >= Math.min(3, spawned.size())
                && arrived >= Math.min(2, spawned.size()));
        lines.add(pass ? "RESULT: PASS" : "RESULT: FAIL");
        for (String line : lines) {
            MahjongMod.LOG.info("[mahjong] mob-test | {}", line);
        }
        try {
            Files.write(REPORT, lines, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            MahjongMod.LOG.error("[mahjong] mob-test 写报告失败", ex);
        }
        server.halt(false);
    }
}
