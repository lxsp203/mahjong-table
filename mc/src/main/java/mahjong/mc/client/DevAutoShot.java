package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.core.Seat;
import mahjong.game.GameState;
import mahjong.mc.MahjongMod;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.registry.ModBlocks;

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
    private static int tick = -1;
    /** 本局结束那一刻的 tick（-1 = 还没等到）。 */
    private static int endShot = -1;

    private DevAutoShot() {
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        if (tick < 0) {
            if (!Files.exists(FLAG)) {
                return;
            }
            MahjongMod.LOG.info("[mahjong] dev auto-shot armed");
            tick = 0;
        }
        tick++;

        MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }

        if (tick == 40) {
            buildScene(server);
        } else if (tick == 100) {
            mc.options.hideGui = true;
        } else if (tick == 115) {
            // 发牌动画中间帧（骰子 45 tick + 发牌 61 tick，约 85~146）
            shot(mc, "deal");
            MahjongMod.LOG.info("[mahjong] shot(deal) at dealTicks={}", TableBlockEntity.lastDealTicks);
        } else if (tick == 200) {
            // 牌局刚走了几步
            shot(mc, "seat");
        } else if (tick == 330) {
            // 同一机位，十几秒之后 —— 牌河应该明显长了
            shot(mc, "seat-later");
        } else if (tick > 330) {
            // 等这一局打完，拍结束那一刻并把四家摊开记进日志
            GameState g = TableBlockEntity.game();
            if (endShot < 0) {
                if (g != null && g.phase() == GameState.Phase.ENDED) {
                    moveCamera(server, 0.5 + 3.473, 100.0, 0.5, 90f, 17f);
                    endShot = tick;
                    dumpSummary(g);
                } else if (tick > 2400) {
                    MahjongMod.LOG.info("[mahjong] 等不到本局结束，直接停（tick {}）", tick);
                    mc.stop();
                }
            } else if (tick == endShot + 12) {
                shot(mc, "hand-over");
                MahjongMod.LOG.info("[mahjong] dev auto-shot done, stopping");
                mc.stop();
            }
        }
    }

    /** 把结束时的四家摊开记进日志，方便回头看这一局长什么样。 */
    private static void dumpSummary(GameState g) {
        if (g.endReason() == GameState.EndReason.WIN) {
            MahjongMod.LOG.info("[mahjong] 本局结束：{} 和牌 ×{} {}",
                    g.winner(), g.winResult().multiplier, g.winResult().parts);
        } else {
            MahjongMod.LOG.info("[mahjong] 本局结束：{}", g.endReason());
        }
        for (Seat s : Seat.values()) {
            MahjongMod.LOG.info("[mahjong]   {} 暗牌 {} 张 手牌[{}] 副露{} 牌河 {} 张",
                    s, g.hand(s).concealedTiles(), g.hand(s), g.hand(s).melds(), g.river(s).size());
        }
        MahjongMod.LOG.info("[mahjong]   牌墙剩 {} 张", g.wall().remaining());
    }

    /** 旁观模式飞到一个点：拍骰子特写用（不会掉下去）。 */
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
        TableBlockEntity.resetDice();
        MahjongMod.LOG.info("[mahjong] dev scene built, player at {}", p.position());
    }
}
