package mahjong.mc.client;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;
import mahjong.mc.server.ServerTables;

/**
 * F 组的开发验收钩子：{@code run\.protect-test} 存在时，在<b>真实的集成服务端</b>里
 * 对"坐着的玩家"依次施加通用伤害 / 魔法伤害 / 爆炸，再离桌施加伤害、最后用
 * {@code fellOutOfWorld} 验证 {@code /kill} 白名单，结果写 {@code run/protect-report.txt}
 * 并停客户端。
 *
 * <p><b>为什么不用真僵尸 / 真骷髅</b>：它们打不打得到人取决于寻路和站位，验收会抖。
 * 这四条路径（近战 / 魔法 / 爆炸 / 弹射物）最终都走 {@code LivingEntity.hurt} →
 * {@code LivingAttackEvent}，所以直接 dispatch 伤害就能把"事件闸门"验到；
 * 真生物的观感留给实机点一遍。</p>
 *
 * <p>配合 {@code run\.autoplay-dev}：登录后服务端会把玩家自动放进空座。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DevSeatProtect {

    private static final Path FLAG = Path.of(".protect-test");
    private static final Path REPORT = Path.of("protect-report.txt");

    private static int tick = -1;
    private static boolean done;
    private static boolean stopping;

    private DevSeatProtect() {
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
            MahjongMod.LOG.info("[mahjong] protect-test armed");
            mc.options.pauseOnLostFocus = false;
            tick = 0;
        }
        tick++;
        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.level == null || mc.player == null) {
            return;
        }
        if (done) {
            if (!stopping) {
                stopping = true;
                MahjongMod.LOG.info("[mahjong] protect-test 收工，停客户端");
                mc.stop();
            }
            return;
        }
        if (tick < 60) {
            return;
        }
        if (server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        if (ServerTables.seatedTable(player) == null) {
            if (tick > 600) {
                report(List.of("RESULT: FAIL（600 tick 内没有入座；记得同时放 .autoplay-dev）"));
                done = true;
            }
            return;
        }
        run(player);
        done = true;
    }

    /** 一次性把四条闸门跑完。 */
    private static void run(ServerPlayer player) {
        List<String> lines = new ArrayList<>();
        lines.add("[seat-protect] dev test · property="
                + System.getProperty("mahjong.seatedProtection", "all"));
        player.setGameMode(GameType.SURVIVAL);
        player.setHealth(player.getMaxHealth());
        float h0 = player.getHealth();
        lines.add("seated: yes @" + player.blockPosition().toShortString() + " hp=" + h0);

        player.hurt(player.damageSources().generic(), 6f);
        lines.add(expectSame("通用/实体伤害（坐着）", h0, player.getHealth()));

        player.hurt(player.damageSources().magic(), 6f);
        lines.add(expectSame("魔法伤害（坐着）", h0, player.getHealth()));

        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        ServerLevel level = (ServerLevel) player.level();
        level.explode(null, x, y + 0.5, z, 3.0f, Level.ExplosionInteraction.NONE);
        double moved = Math.sqrt(player.distanceToSqr(x, y, z));
        lines.add(expectSame("爆炸伤害（坐着）", h0, player.getHealth()));
        lines.add((moved < 0.2 ? "PASS" : "FAIL") + " 爆炸击退：位移 " + String.format("%.2f", moved));

        ServerTables.devAuto(player.getUUID(), false);   // 关掉自动补座，否则下一 tick 又被塞回去
        ServerTables.leaveByCommand(player);
        lines.add((ServerTables.seatedTable(player) == null ? "PASS" : "FAIL") + " 离桌后登记已清");
        float h1 = player.getHealth();
        player.hurt(player.damageSources().generic(), 4f);
        lines.add((player.getHealth() < h1 ? "PASS" : "FAIL")
                + " 离桌后通用伤害生效：hp " + h1 + " -> " + player.getHealth());

        // /kill 与虚空走 fellOutOfWorld：这是唯一允许穿过免伤的两条路。
        player.invulnerableTime = 0;
        player.hurt(player.damageSources().fellOutOfWorld(), Float.MAX_VALUE);
        lines.add((player.isDeadOrDying() ? "PASS" : "FAIL") + " /kill 白名单（fellOutOfWorld）");

        long fails = lines.stream().filter(s -> s.startsWith("FAIL")).count();
        lines.add(fails == 0 ? "RESULT: PASS" : "RESULT: FAIL (" + fails + ")");
        report(lines);
    }

    private static String expectSame(String name, float before, float after) {
        return (after == before ? "PASS " : "FAIL ") + name + "：hp " + before + " -> " + after;
    }

    private static void report(List<String> lines) {
        for (String line : lines) {
            MahjongMod.LOG.info("[mahjong] protect-test | {}", line);
        }
        try {
            Files.write(REPORT, lines, StandardCharsets.UTF_8);
        } catch (Exception e) {
            MahjongMod.LOG.error("[mahjong] protect-test 写报告失败", e);
        }
    }
}
