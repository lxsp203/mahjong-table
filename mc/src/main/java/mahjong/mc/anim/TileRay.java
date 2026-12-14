package mahjong.mc.anim;

import java.util.ArrayList;
import java.util.List;

import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;
import mahjong.mc.layout.TileGeo;

/** 桌布坐标系中的鼠标射线。方向无需归一化，同一条射线的 t 可直接比较远近。 */
public record TileRay(double x, double y, double z, double dx, double dy, double dz) {
    private record Plane(double x, double y, double z, double distance) {}
    private static final Plane[] HULL = hull();

    // 从实际牌模采样凸包，保留倒角，凹刻笔画作为可点击的连续正面。
    private static Plane[] hull() {
        List<Plane> planes = new ArrayList<>();
        var tile = new PlacedTile(0, 0, 0, 0, TableGeom.TILE_W, TableGeom.TILE_H, TableGeom.TILE_T,
                PlacedTile.Face.SOUTH, PlacedTile.Zone.HAND, 0);
        TileGeo.emit(tile, 0, new TileGeo.Sink() {
            @Override public boolean engraved() { return false; }

            @Override public void quad(int slot,
                    float ax, float ay, float az, float bx, float by, float bz,
                    float cx, float cy, float cz, float ex, float ey, float ez,
                    float nx, float ny, float nz) {
                planes.add(new Plane(nx, ny, nz, nx * ax + ny * ay + nz * az));
            }
        });
        return planes.toArray(Plane[]::new);
    }

    /** 将射线逆变换到牌的局部坐标，然后用每个外表面的半空间裁剪。 */
    public double hit(TilePose pose) {
        double c = Math.cos(pose.yaw()), s = Math.sin(pose.yaw());
        double a = Math.cos(pose.pitch()), b = Math.sin(pose.pitch());
        double ox = x - pose.x(), oy = y - pose.y(), oz = z - pose.z();
        double px = c*ox - s*oz, pz = s*ox + c*oz;
        double vx = c*dx - s*dz, vz = s*dx + c*dz;
        double py = a*oy + b*pz, vy = a*dy + b*vz;
        pz = a*pz - b*oy;
        vz = a*vz - b*dy;
        double near = 0, far = Double.POSITIVE_INFINITY;
        for (Plane plane : HULL) {
            double gap = plane.distance - (plane.x*px + plane.y*py + plane.z*pz);
            double speed = plane.x*vx + plane.y*vy + plane.z*vz;
            if (Math.abs(speed) < 1e-10) {
                if (gap < 0) return Double.POSITIVE_INFINITY;
            } else {
                if (speed < 0) near = Math.max(near, gap / speed);
                else far = Math.min(far, gap / speed);
                if (far < near) return Double.POSITIVE_INFINITY;
            }
        }
        return far < Double.POSITIVE_INFINITY ? near : Double.POSITIVE_INFINITY;
    }
}
