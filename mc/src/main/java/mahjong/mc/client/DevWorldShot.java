package mahjong.mc.client;

import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import mahjong.mc.MahjongMod;

/**
 * 开发钩子：<b>世界里</b>自动截图（不是 GUI 截图）。
 *
 * <p>{@code .gui-shot} 拍的是六屏界面，看不到 3D 桌体；这个钩子拍玩家眼前的世界，
 * 用来验"牌桌在游戏里到底长什么样"。</p>
 *
 * <p>跑法：在客户端工作目录放一个空文件 {@code .world-shot}，进世界后它会依次拍 4 张：</p>
 * <ol>
 *   <li>{@code world-1-normal.png} —— 正常</li>
 *   <li>{@code world-2-noshadow.png} —— 不画地面阴影</li>
 *   <li>{@code world-3-notiles.png} —— 不画牌</li>
 *   <li>{@code world-4-nobody.png} —— 不画桌体（只剩牌）</li>
 * </ol>
 * <p>四张放在一起就能一眼看出问题出在"哪一层"。拍完自己删掉 flag 文件。</p>
 */
@Mod.EventBusSubscriber(modid = MahjongMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class DevWorldShot {

    private static final Path FLAG = Path.of(".world-shot");
    /** 进世界后先等这么多 tick，让区块 / 光照 / 发牌动画都稳定下来。 */
    private static final int SETTLE = 280;
    /** 每张之间隔多少 tick（grab 读的是上一帧，隔几帧最稳）。 */
    private static final int GAP = 6;

    private static int tick = -1;
    private static int step = 0;
    private static int waitUntil = 0;

    private DevWorldShot() {
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (tick < 0) {
            if (!Files.exists(FLAG) || mc.player == null || mc.level == null) {
                return;
            }
            tick = 0;
            step = 0;
            waitUntil = SETTLE;
            aimAtTable(mc);
            ClientEvents.DEV_NO_AUTO_INPUT = true;
            mc.setScreen(null);
            mc.options.hideGui = true;      // 提前藏 HUD：grab 读上一帧，当场设来不及
            MahjongMod.LOG.info("[mahjong] world-shot：已进世界，等 {} tick 开始拍", SETTLE);
            return;
        }
        tick++;
        if (mc.player == null || mc.level == null) {
            return;
        }
        // 入座 / 开一局：要放在 waitUntil 早退之前，否则永远轮不到
        if (step == 0 && tick == 30) {
            sitDown(mc);
            return;
        }
        if (step == 0 && tick == 50) {
            if (mc.player != null && mc.player.connection != null) {
                // 上一次停在 SETTLING：先确认，桌子才会开下一局
                mc.player.connection.sendCommand("mahjong confirm");
                mc.player.connection.sendCommand("mahjong start");
            }
            return;
        }
        if (tick < waitUntil) {
            return;
        }
        switch (step) {
            // 注意顺序：先设开关，等 GAP 帧让画面真的按新开关重画，再拍。
            // Screenshot.grab 读的是**上一帧**的 framebuffer —— 设完立刻拍，拍到的是旧画面。
            case 0 -> {
                setFlags(false, false, false);
                step = 1;
                waitUntil = tick + GAP;
            }
            case 1 -> {
                shot(mc, "world-1-normal");
                setFlags(true, false, false);
                step = 2;
                waitUntil = tick + GAP;
            }
            case 2 -> {
                shot(mc, "world-2-noshadow");
                setFlags(false, true, false);
                step = 3;
                waitUntil = tick + GAP;
            }
            case 3 -> {
                shot(mc, "world-3-notiles");
                setFlags(false, false, true);
                step = 4;
                waitUntil = tick + GAP;
            }
            case 4 -> {
                shot(mc, "world-4-nobody");
                step = 5;
                waitUntil = tick + GAP;
            }
            default -> {
                setFlags(false, false, false);
                ClientEvents.DEV_NO_AUTO_INPUT = false;
                mc.options.hideGui = false;
                try {
                    Files.deleteIfExists(FLAG);
                } catch (Exception ignored) {
                    // 删不掉就留着，下次进世界再拍一遍
                }
                MahjongMod.LOG.info("[mahjong] world-shot：四张拍完，flag 已删");
                tick = -1;
            }
        }
    }

    /**
     * 把镜头对准桌子、顺手把时间拨到白天。
     *
     * <p>不带这段的话，截图取决于"玩家上次停在哪、几点钟" —— 第一次拍就是半夜下雨，
     * 黑得看不出任何细节。单人档里 {@code time set day} 一般有权限，失败也无所谓。</p>
     */
    private static void aimAtTable(Minecraft mc) {
        try {
            if (mc.player != null && mc.player.connection != null) {
                mc.player.connection.sendCommand("gamerule doDaylightCycle false");
                mc.player.connection.sendCommand("time set noon");
                mc.player.connection.sendCommand("weather clear");

            }
        } catch (Exception e) {
            MahjongMod.LOG.info("[mahjong] world-shot：拨时间失败（多半没 OP）{}", e.toString());
        }
        // 没坐下的人收不到座位包，所以直接扫身边的方块找桌子
        BlockPos master = null;
        if (mc.level != null && mc.player != null) {
            BlockPos p = mc.player.blockPosition();
            for (int dx = -10; dx <= 10 && master == null; dx++) {
                for (int dz = -10; dz <= 10 && master == null; dz++) {
                    for (int dy = -2; dy <= 2 && master == null; dy++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        var state = mc.level.getBlockState(q);
                        if (state.is(mahjong.mc.registry.ModBlocks.TABLE.get())) {
                            master = mahjong.mc.block.TableBlock.masterPos(q, state);
                        }
                    }
                }
            }
        }
        if (master == null || mc.player == null) {
            return;
        }
        var size = mahjong.mc.block.TableBlock.sizeAt(mc.level, master);
        double cx = master.getX() + size.half;
        double cy = master.getY() + size.top;
        double cz = master.getZ() + size.half;
        double dx = cx - mc.player.getX();
        double dy = cy - (mc.player.getY() + mc.player.getEyeHeight());
        double dz = cz - mc.player.getZ();
        float yaw = (float) (Math.toDegrees(Math.atan2(-dx, dz)));
        float pitch = (float) Math.toDegrees(Math.atan2(-dy, Math.sqrt(dx * dx + dz * dz)));
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
        mc.player.setOldPosAndRot();
        MahjongMod.LOG.info("[mahjong] world-shot：镜头对准 ({},{},{}) yaw={} pitch={}",
                cx, cy, cz, yaw, pitch);
    }

    /** 站到桌边右键一下（走真正的交互包，和玩家自己点右键同一条路）。 */
    private static void sitDown(Minecraft mc) {
        if (mc.player == null || mc.gameMode == null || mc.level == null) {
            return;
        }
        BlockPos p = mc.player.blockPosition();
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos q = p.offset(dx, dy, dz);
                    if (mc.level.getBlockState(q).is(mahjong.mc.registry.ModBlocks.TABLE.get())) {
                        var hit = new net.minecraft.world.phys.BlockHitResult(
                                net.minecraft.world.phys.Vec3.atCenterOf(q),
                                net.minecraft.core.Direction.UP, q, false);
                        mc.gameMode.useItemOn(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
                        MahjongMod.LOG.info("[mahjong] world-shot：右键桌子 {}", q);
                        return;
                    }
                }
            }
        }
    }

    private static void setFlags(boolean noShadow, boolean noTiles, boolean noBody) {
        TableRenderer.DBG_NO_SHADOW = noShadow;
        TableRenderer.DBG_NO_TILES = noTiles;
        TableRenderer.DBG_NO_BODY = noBody;
    }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, "mahjong-" + name + ".png",
                mc.getMainRenderTarget(),
                c -> MahjongMod.LOG.info("[mahjong] world-shot {}: {}", name, c.getString()));
    }
}
