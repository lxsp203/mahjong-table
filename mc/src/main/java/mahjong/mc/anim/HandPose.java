package mahjong.mc.anim;

import mahjong.mc.anim.ArmRig.Point;
import mahjong.mc.anim.ArmRig.Side;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.TableGeom;

/** 桌心坐标。手的位置从地面量起，牌位从桌布量起。 */
public record HandPose(Point tip, double roll) {
    public record Bones(Point shoulder, Point elbow, Point wrist) {}
    public static final double RAISE = .031;
    public static final double TILT = Math.toRadians(5);
    public static final int HOVER_MS = 100;

    public static double smooth(double t) {
        return Motion.ease(Math.max(0, Math.min(1, t)));
    }

    public static Side choose(int index, int count, Side main, Side previous) {
        double offset = index - (count - 1) * .5;
        if (Math.abs(offset) <= .5) return previous == null ? main : previous;
        return offset < 0 ? Side.LEFT : Side.RIGHT;
    }

    public static TilePose raised(PlacedTile t, double amount) {
        return new TilePose(t.cx(), t.cy() + RAISE * amount, t.cz(),
                TilePose.yaw(t.face(), t.faceDir()), TILT * amount);
    }

    public static Point local(int seat, double left, double y, double radius) {
        double[] axis = ArmRig.inward(seat);
        return new Point(axis[1] * left - axis[0] * radius, y,
                -axis[0] * left - axis[1] * radius);
    }

    public static HandPose tucked(int seat, Side side) {
        return new HandPose(local(seat, side.sign() * .50, .86, 3.08), .04 * side.sign());
    }

    public static HandPose near(int seat, Side side, TilePose tile, double up, double out, double roll) {
        Point p = new Point(tile.x(), TableGeom.TABLE_TOP_Y + tile.y(), tile.z());
        return new HandPose(p.plus(local(seat, .035 * side.sign(), up, out)), roll * side.sign());
    }

    /** 悬停时让手从牌的外侧靠近，给牌面留出视线。 */
    public static HandPose hover(int seat, Side side, TilePose tile, double breath) {
        HandPose above = near(seat, side, tile, .175 + breath, .040, .20 + breath * 4);
        HandPose edge = new HandPose(above.tip.plus(local(seat, .154 * side.sign(), 0, 0)), above.roll);
        // 中间牌从桌沿下侧接近，避免前臂横过邻牌。越靠近两端越能从侧面伸手。
        double left = ArmRig.alongOf(seat, new Point(tile.x(), 0, tile.z()));
        HandPose low = new HandPose(local(seat, left * .76 + side.sign() * .07,
                1.002 + breath, 2.64), side.sign() * (.23 + breath * 4));
        return low.mix(edge, smooth((Math.abs(left) - .68) / .16));
    }

    public HandPose mix(HandPose other, double weight) {
        return new HandPose(tip.plus(other.tip.minus(tip).times(weight)), roll + (other.roll - roll) * weight);
    }

    /** 双骨解析解。沿肩腕轴投影肘部外展方向，避免左右手内翻。
     * 够远牌时肩随身体向前探，保留小弯曲，保证手始终落在目标上。 */
    public Bones solve(int seat, Side side) {
        Point shoulder = local(seat, .40 * side.sign(), 1.24, 3.46);
        Point delta = tip.minus(shoulder);
        double distance = delta.length();
        if (distance < 1e-6) return new Bones(shoulder, shoulder.plus(local(seat, .54 * side.sign(), 0, 0)), tip);
        Point axis = delta.times(1 / distance);
        double reach = Math.min(distance, 1.075);
        shoulder = tip.minus(axis.times(reach));
        Point pole = local(seat, side.sign() * .85, -.58, .16);
        Point bend = pole.minus(axis.times(dot(pole, axis)));
        if (bend.length() < 1e-6) {
            Point back = local(seat, 0, 0, 1);
            bend = back.minus(axis.times(dot(back, axis)));
        }
        double height = Math.sqrt(.55 * .55 - reach * reach / 4);
        Point elbow = shoulder.plus(axis.times(reach / 2)).plus(bend.times(height / bend.length()));
        return new Bones(shoulder, elbow, tip);
    }

    private static double dot(Point a, Point b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }
}
