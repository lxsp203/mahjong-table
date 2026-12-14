package mahjong.mc.anim;

import mahjong.mc.anim.ArmRig.Point;
import mahjong.mc.anim.ArmRig.Side;

/**
 * 从肩到腕连续扫掠方形截面。关节处用与两段骨骼都相切的圆弧过渡，
 * 各面共享截面角点，肘部没有封口面。坐标与 HandPose 一致。
 */
public final class ArmMesh {
    private static final Point UP = new Point(0, 1, 0);
    private static final double PIXEL = AnimTuning.ARM_SCALE / 16;
    // 大于宽臂含袖层的半对角线，弯曲时内侧的顶点仍沿弧线向前。
    private static final double RADIUS = .19;
    private static final int ARC_STEPS = 4;
    private static final int LAST = ARC_STEPS + 4;

    /** 每四个顶点为一个面。贴图坐标按 64×64 皮肤的像素计。 */
    @FunctionalInterface
    public interface Sink {
        void vertex(Point position, Point normal, float u, float v);
    }

    private record Section(Point center, Point tangent, Point x, Point z, double fraction) {
        Point normal(int face) {
            return switch (face) {
                case 0 -> x.times(-1);
                case 1 -> z.times(-1);
                case 2 -> x;
                default -> z;
            };
        }
    }

    private final Section[] sections = new Section[LAST + 1];
    private final Point[][] corners = new Point[LAST + 1][4];
    private final Side side;
    private final int width;
    private final int last;

    public ArmMesh(int seat, Side side, HandPose pose, boolean slim) {
        this.side = side;
        width = slim ? 3 : 4;
        var bones = pose.solve(seat, side);
        Point a = unit(bones.elbow().minus(bones.shoulder()));
        Point b = unit(bones.wrist().minus(bones.elbow()));
        Point sum = a.plus(b);
        Point mid = sum.length() < 1e-7 ? a : unit(sum);
        Point right = HandPose.local(seat, -1, 0, 0);
        // 先确定一个公共朝向，再沿曲线平行移动。两段骨骼不各自猜测截面的转角。
        Point base = mid.y() < -.99999 ? right : transport(right, UP, mid);
        double half = Math.acos(Math.min(1, .5 * sum.length()));
        if (half < 1e-5 || sum.length() < 1e-7) {
            last = 2;
            section(0, bones.shoulder(), mid, mid, base, pose.roll(), 0);
            section(1, bones.elbow(), mid, mid, base, pose.roll(), .5);
            section(2, bones.wrist(), mid, mid, base, pose.roll(), 1);
            return;
        }
        last = LAST;
        Point inward = unit(b.minus(a));
        double length = bones.shoulder().distance(bones.elbow());
        double cut = Math.min(RADIUS * Math.tan(half), length * .85);
        double radius = cut / Math.tan(half);
        double straight = length - cut;
        double arc = 2 * half * radius;
        double total = 2 * straight + arc;
        for (int i = 0; i < 2; i++) {
            double offset = straight * i / 2;
            section(i, bones.shoulder().plus(a.times(offset)), a, mid, base, pose.roll(), offset / total);
            section(last - i, bones.wrist().minus(b.times(offset)), b, mid, base, pose.roll(), 1 - offset / total);
        }
        for (int i = 0; i <= ARC_STEPS; i++) {
            double t = (double) i / ARC_STEPS;
            double angle = (2 * t - 1) * half;
            double sin = Math.sin(angle), cos = Math.cos(angle);
            Point center = bones.elbow().plus(mid.times(radius * sin))
                    .plus(inward.times(radius * (1 / Math.cos(half) - cos)));
            Point tangent = mid.times(cos).plus(inward.times(sin));
            section(i + 2, center, tangent, mid, base, pose.roll(), (straight + arc * t) / total);
        }
    }

    private void section(int index, Point center, Point tangent, Point mid, Point base,
                         double roll, double fraction) {
        Point x = transport(base, mid, tangent);
        Point z = cross(x, tangent);
        double angle = roll * (.32 + .68 * HandPose.smooth(fraction));
        Point rotated = x.times(Math.cos(angle)).minus(z.times(Math.sin(angle)));
        sections[index] = new Section(center, tangent, rotated, cross(rotated, tangent), fraction);
    }

    /** 两个单位切向量之间的最短旋转，v 垂直于 from。 */
    private static Point transport(Point v, Point from, Point to) {
        return v.minus(from.plus(to).times(dot(v, to) / (1 + dot(from, to))));
    }

    private static Point unit(Point p) {
        return p.times(1 / p.length());
    }

    private static double dot(Point a, Point b) {
        return a.x()*b.x() + a.y()*b.y() + a.z()*b.z();
    }

    private static Point cross(Point a, Point b) {
        return new Point(a.y()*b.z() - a.z()*b.y(), a.z()*b.x() - a.x()*b.z(), a.x()*b.y() - a.y()*b.x());
    }

    /** 底层和袖层共用一条中心线及旋转。只在肩端和腕端将袖层向外延长。 */
    public void emit(boolean sleeve, Sink sink) {
        double extra = sleeve ? .20 * PIXEL : 0;
        for (int i = 0; i <= last; i++) {
            Section s = sections[i];
            Point center = s.center;
            if (sleeve && (i == 0 || i == last)) center = center.plus(s.tangent.times(i == 0 ? -extra : extra));
            Point x = s.x.times(width * .5 * PIXEL + extra);
            Point z = s.z.times(2 * PIXEL + extra);
            Point left = center.minus(x), right = center.plus(x);
            corners[i][0] = left.plus(z);
            corners[i][1] = left.minus(z);
            corners[i][2] = right.minus(z);
            corners[i][3] = right.plus(z);
        }

        int u = side == Side.LEFT ? (sleeve ? 48 : 32) : 40;
        int v = side == Side.LEFT ? 48 : (sleeve ? 32 : 16);
        int start = u;
        for (int face = 0; face < 4; face++) {
            int next = (face + 1) & 3;
            int end = start + (face % 2 == 0 ? 4 : width);
            Point n0 = sections[0].normal(face);
            float v0 = v + 4;
            for (int i = 1; i <= last; i++) {
                Point n1 = sections[i].normal(face);
                // 按中心线弧长连续映射原版 12 行纹理，肘部中心恰在第 6 行的边界。
                float v1 = (float) (v + 4 + 12 * sections[i].fraction);
                sink.vertex(corners[i-1][face], n0, start, v0);
                sink.vertex(corners[i][face], n1, start, v1);
                sink.vertex(corners[i][next], n1, end, v1);
                sink.vertex(corners[i-1][next], n0, end, v0);
                n0 = n1;
                v0 = v1;
            }
            start = end;
        }
        cap(sink, 0, u + 4, v);
        cap(sink, last, u + 4 + width, v);
    }

    private void cap(Sink sink, int index, int u, int v) {
        Point normal = sections[index].tangent.times(index == 0 ? -1 : 1);
        for (int i = 0; i < 4; i++) {
            int corner = index == 0 ? i : 3 - i;
            sink.vertex(corners[index][corner], normal, u + (corner >= 2 ? width : 0),
                    v + (corner == 1 || corner == 2 ? 4 : 0));
        }
    }
}
