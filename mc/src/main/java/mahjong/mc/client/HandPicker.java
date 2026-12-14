package mahjong.mc.client;

import java.util.Arrays;
import java.util.List;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import mahjong.mc.anim.HandPose;
import mahjong.mc.anim.TilePose;
import mahjong.mc.anim.TileRay;
import mahjong.mc.block.TableBlock;
import mahjong.mc.block.TableBlockEntity;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.net.ClientHands;

/** 只收集当前选牌窗口本帧实际绘制的本家立牌。矩阵包含相机摇晃、FOV、桌体缩放与桌高。 */
final class HandPicker {
    static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("mahjong.pick"));
    private final PlacedTile[] slots = new PlacedTile[TableGeom.HAND_SLOTS];
    private final TilePose[] visible = new TilePose[slots.length];
    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f inverse = new Matrix4f();
    private final Vector3f start = new Vector3f(), direction = new Vector3f();
    private TableBlockEntity desk;
    private int count;
    private boolean ready;

    void clear() {
        desk = null;
        ready = false;
        Arrays.fill(visible, null);
    }

    void begin(TableBlockEntity be, ClientHands.View hand) {
        count = hand.kinds().length;
        if (count == 0 || count > slots.length || be.viewerSeat() != hand.seat()) return;
        if (collect(be.tilesFor(), hand)) desk = be;
    }

    private boolean collect(List<PlacedTile> tiles, ClientHands.View hand) {
        // Layout.band 从右往左排列。同种牌按槽位区分，副露和摸牌间隙不占下标。
        var face = Layout.outward(hand.seat());
        int index = count;
        for (var tile : tiles) {
            if (tile.zone() != PlacedTile.Zone.HAND || tile.face() != face) continue;
            if (--index < 0 || !tile.revealed() || tile.kind() != hand.kinds()[index]) return false;
            slots[index] = tile;
        }
        return index == 0;
    }

    void rendered(BlockPos master, PlacedTile tile, Matrix4f modelView, double lift) {
        if (desk == null || !desk.getBlockPos().equals(master)) return;
        for (int index = 0; index < count; index++) {
            if (slots[index] != tile) continue;
            if (!ready) {
                RenderSystem.getProjectionMatrix().mul(modelView, projection);
                projection.translate(0, (float) TableGeom.TABLE_TOP_Y, 0);
                projection.invert(inverse);
                ready = true;
            }
            visible[index] = HandPose.raised(tile, lift);
            return;
        }
    }

    boolean ready() {
        return ready && !desk.isRemoved() && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    int pick(double x, double y, int width, int height, int previous) {
        if (!ready() || x < 0 || y < 0 || x >= width || y >= height) return -1;
        float u = (float) (2*x/width - 1), v = (float) (1 - 2*y/height);
        inverse.transformProject(start.set(u, v, -1));
        inverse.transformProject(direction.set(u, v, 0)).sub(start);
        if (!start.isFinite() || !direction.isFinite()) return -1;
        TileRay ray = new TileRay(start.x, start.y, start.z, direction.x, direction.y, direction.z);
        int hit = -1;
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            if (visible[i] == null) continue;
            double t = ray.hit(visible[i]);
            if (t < nearest) {
                nearest = t;
                hit = i;
            }
        }
        // 光标停在下沿时，牌抬起后保留原来的落点，防止反复升降。实际可见的邻牌优先。
        if (hit < 0 && previous >= 0 && previous < count && visible[previous] != null) {
            nearest = ray.hit(HandPose.raised(slots[previous], 0));
            if (Double.isFinite(nearest)) hit = previous;
        }
        return hit >= 0 && unobstructed(ray, nearest) ? hit : -1;
    }

    private boolean unobstructed(TileRay ray, double t) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || desk.getLevel() != mc.level) return false;
        var size = desk.size();
        Vec3 to = desk.tableCenter().add((ray.x()+t*ray.dx())*size.scale,
                size.top + (ray.y()+t*ray.dy())*size.scale, (ray.z()+t*ray.dz())*size.scale);
        Vec3 from = mc.gameRenderer.getMainCamera().getPosition();
        var block = mc.level.clip(new ClipContext(from, to, ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE, mc.player));
        if (block.getType() == HitResult.Type.MISS) return true;
        var pos = block.getBlockPos();
        var state = mc.level.getBlockState(pos);
        return state.getBlock() instanceof TableBlock && TableBlock.masterPos(pos, state).equals(desk.getBlockPos());
    }

    /** 自动验收用真实渲染矩阵取得牌心，随后仍走和鼠标相同的输入路径。 */
    Vector3f center(int index) {
        if (!ready() || index < 0 || index >= count || visible[index] == null) return null;
        TilePose p = visible[index];
        return projection.transformProject(new Vector3f((float) p.x(), (float) p.y(), (float) p.z()));
    }
}
