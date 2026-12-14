package mahjong.mc.anim;

import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;

/** 标准牌的刚体姿态。局部 +Z 为正面，+Y 为字头。先绕 X 翻转，再绕 Y 转向。 */
public record TilePose(double x, double y, double z, double yaw, double pitch) {
    public static double yaw(PlacedTile.Face face, int dir) {
        return switch (face) {
            case EAST -> Math.PI / 2;
            case SOUTH -> 0;
            case WEST -> -Math.PI / 2;
            case NORTH -> Math.PI;
            case UP -> (3 - dir) * Math.PI / 2;
            case DOWN -> (1 - dir) * Math.PI / 2;
        };
    }

    private static double pitch(PlacedTile.Face face) {
        return face == PlacedTile.Face.UP ? -Math.PI / 2
                : face == PlacedTile.Face.DOWN ? Math.PI / 2 : 0;
    }

    public static TilePose between(PlacedTile.Face from, int startDir, PlacedTile.Face to, int endDir,
                                   double x, double y, double z, double amount) {
        double start = yaw(from, startDir);
        double delta = Math.IEEEremainder(yaw(to, endDir) - start, Math.PI * 2);
        double angle = pitch(from) + (pitch(to) - pitch(from)) * amount;
        // 旋转过程中盒子最低的棱始终在桌面之上。
        double floor = (Math.abs(Math.cos(angle)) * TableGeom.TILE_H
                + Math.abs(Math.sin(angle)) * TableGeom.TILE_T) / 2;
        return new TilePose(x, Math.max(y, floor), z, start + amount * delta, angle);
    }
}
