package mahjong.mc.anim;

import mahjong.mc.layout.TableGeom;

/**
 * 第一人称手臂的纯数学（P2.1）：肩点 + 探身 + 两段 IK + 目标夹紧。**零 Minecraft 依赖。**
 *
 * <h2>A 方案：肩点跟着悬停的那一格走</h2>
 *
 * <p>手臂只有 {@link AnimTuning#ARM_REACH} = 0.75 格，而手牌带是 14 格 × 0.125 = <b>1.75 格宽</b>。
 * §13.2 的 0.742 只算了"肩在身体中心、目标在牌心中心"的径向/垂直距离；两端 ±0.84 格时，
 * 就算肩点放在身体中心也要 1.12 格 —— 固定肩点下"四座位 × 14 格 ≤ 0.05"不可能成立。</p>
 *
 * <p>所以肩点允许沿桌边**侧移**（最多 {@link AnimTuning#ARM_LATERAL_MAX}），跟着当前悬停的
 * 那一张手牌走；同时前探加深到 {@link AnimTuning#ARM_LEAN_FORWARD}、下沉
 * {@link AnimTuning#ARM_LEAN_DOWN}。实体本身不动（座位锁仍然把玩家钉在锚点上），
 * 侧移只发生在<b>渲染出来的肩点</b>上。</p>
 *
 * <h2>骨架与 IK</h2>
 *
 * <pre>
 *   肩 ──0.30── 肘 ──0.35── 腕 ──0.10── 指尖
 * </pre>
 *
 * <p>两段骨用余弦定理解：先按"指尖 = 目标、手 0.10 格沿前臂方向"反推腕点，再在
 * 肩→腕的轴上解肘。肘往<b>下方</b>弯（牌桌在手的下方），手臂看起来是自然垂下再伸出去。
 * 目标超出 0.75 时整条手臂沿方向伸直，指尖落在可达球面上，{@link Arm#reachable()} 为 false。</p>
 *
 * <h2>坐标</h2>
 *
 * <p>x/z 相对桌心，<b>y 相对地面</b>（不是桌面）：桌面上表面在
 * {@link TableGeom#TABLE_TOP_Y} = 0.85，牌心在 0.85 + 0.0845 ≈ 0.935，肩在
 * {@link AnimTuning#SHOULDER_Y} = 1.42。渲染器只要再加主块的 y 就是世界坐标。</p>
 */
public final class ArmRig {

    /** 一个三维点（桌心坐标系，y 相对地面）。 */
    public record Point(double x, double y, double z) {

        public Point plus(Point o) {
            return new Point(x + o.x, y + o.y, z + o.z);
        }

        public Point minus(Point o) {
            return new Point(x - o.x, y - o.y, z - o.z);
        }

        public Point times(double k) {
            return new Point(x * k, y * k, z * k);
        }

        public double length() {
            return Math.sqrt(x * x + y * y + z * z);
        }

        public double distance(Point o) {
            return minus(o).length();
        }
    }

    /** 哪只手。<b>+along 是座位的左手边</b>，所以 LEFT 的侧面偏移是 +，RIGHT 是 −。 */
    public enum Side {
        RIGHT(-1),
        LEFT(1);

        private final int sign;

        Side(int sign) {
            this.sign = sign;
        }

        public int sign() {
            return sign;
        }
    }

    /**
     * 解出来的一条手臂。
     *
     * @param shoulder  肩点（已含探身/侧移）
     * @param elbow     肘
     * @param wrist     腕
     * @param fingertip 指尖
     * @param reachable 目标有没有落在 [0.15, 0.75] 的可达区间里
     * @param error     指尖到目标的距离（可达时 ≈0，不可达时 = 超出的部分）
     */
    public record Arm(Point shoulder, Point elbow, Point wrist, Point fingertip,
                      boolean reachable, double error) {
    }

    private ArmRig() {
    }

    // ------------------------------------------------------------------
    // 座位坐标系
    // ------------------------------------------------------------------

    /** 座位锚点 {@code {dx, dz}}（和 {@code TableGeom.seatAnchor} 同一个来源）。 */
    public static double[] seatAnchor(int seat) {
        return TableGeom.seatAnchor(seat);
    }

    /** 该座位"朝桌心"的单位方向 {@code {dx, dz}}。 */
    public static double[] inward(int seat) {
        double[] a = seatAnchor(seat);
        return new double[] {-a[0] / TableGeom.SEAT_R, -a[1] / TableGeom.SEAT_R};
    }

    /**
     * 该座位"沿桌边、朝玩家左手边"的单位方向 {@code {dx, dz}}。
     *
     * <p>和 {@code Layout.wx/wz} 的 {@code +along} 同一个方向：东 +Z、南 −X、西 −Z、北 +X。</p>
     */
    public static double[] along(int seat) {
        double[] a = seatAnchor(seat);
        return new double[] {-a[1] / TableGeom.SEAT_R, a[0] / TableGeom.SEAT_R};
    }

    /** 目标点在该座位坐标系里的"沿桌边"坐标（左手边为正）。 */
    public static double alongOf(int seat, Point target) {
        double[] a = seatAnchor(seat);
        double[] l = along(seat);
        return (target.x - a[0]) * l[0] + (target.z - a[1]) * l[1];
    }

    // ------------------------------------------------------------------
    // 肩点
    // ------------------------------------------------------------------

    /**
     * 一个肩点。
     *
     * @param seat         座位
     * @param lateral      沿桌边的侧移（正 = 左手边）
     * @param leanForward  朝桌心前探（格）
     * @param leanDown     下沉（格）
     */
    public static Point shoulder(int seat, double lateral, double leanForward, double leanDown) {
        double[] a = seatAnchor(seat);
        double[] in = inward(seat);
        double[] al = along(seat);
        return new Point(
                a[0] + in[0] * leanForward + al[0] * lateral,
                AnimTuning.SHOULDER_Y - leanDown,
                a[1] + in[1] * leanForward + al[1] * lateral);
    }

    /** 静止时的肩点：不探身，在身体侧面。 */
    public static Point restShoulder(int seat, Side side) {
        return shoulder(seat, AnimTuning.ARM_REST_LATERAL * side.sign(), 0, 0);
    }

    /**
     * 伸手去够 {@code target} 时的肩点：沿桌边侧移到目标那一格（最多 ±0.70），
     * 再前探 0.60、下沉 0.24。
     */
    public static Point reachShoulder(int seat, Point target) {
        double lateral = Math.max(-AnimTuning.ARM_LATERAL_MAX,
                Math.min(AnimTuning.ARM_LATERAL_MAX, alongOf(seat, target)));
        return shoulder(seat, lateral, AnimTuning.ARM_LEAN_FORWARD, AnimTuning.ARM_LEAN_DOWN);
    }

    // ------------------------------------------------------------------
    // 求解
    // ------------------------------------------------------------------

    /**
     * 伸手够 {@code target}：自动算侧移后的肩点，再解 IK。
     *
     * <p>这是渲染层 / 输入层 hover 应该用的入口 —— 目标点必须来自当前这一帧的
     * {@code Layout}（同一份手牌顺序），不要自己另算。</p>
     */
    public static Arm reach(int seat, Point target) {
        return solve(reachShoulder(seat, target), target);
    }

    /**
     * 给定肩点，解两段骨 + 手。
     *
     * @param shoulder 肩点
     * @param target   指尖目标
     */
    public static Arm solve(Point shoulder, Point target) {
        Point delta = target.minus(shoulder);
        double d = delta.length();
        Point dir;
        if (d < 1e-9) {
            dir = new Point(1, 0, 0);
        } else {
            dir = delta.times(1.0 / d);
        }

        double clamped = Math.max(AnimTuning.ARM_MIN,
                Math.min(AnimTuning.ARM_REACH, d));
        double wristDist = clamped - AnimTuning.ARM_HAND;
        Point wrist = shoulder.plus(dir.times(wristDist));

        // 余弦定理：肩→腕 距离已知，解肘
        double l1 = AnimTuning.ARM_UPPER;
        double l2 = AnimTuning.ARM_FOREARM;
        double a = (l1 * l1 - l2 * l2 + wristDist * wristDist) / (2 * wristDist);
        double h = Math.sqrt(Math.max(0, l1 * l1 - a * a));
        Point bend = bendDown(dir);
        Point elbow = shoulder.plus(dir.times(a)).plus(bend.times(h));

        Point fingertip = shoulder.plus(dir.times(clamped));
        boolean reachable = d >= AnimTuning.ARM_MIN - 1e-9 && d <= AnimTuning.ARM_REACH + 1e-9;
        return new Arm(shoulder, elbow, wrist, fingertip, reachable, fingertip.distance(target));
    }

    /** 肘的弯折方向：垂直于手臂、尽量朝下。手臂竖直时退回 +Z。 */
    private static Point bendDown(Point dir) {
        Point down = new Point(0, -1, 0);
        double dot = dir.x * down.x + dir.y * down.y + dir.z * down.z;
        Point perp = new Point(down.x - dir.x * dot, down.y - dir.y * dot, down.z - dir.z * dot);
        double len = perp.length();
        if (len < 1e-9) {
            return new Point(0, 0, 1);
        }
        return perp.times(1.0 / len);
    }

    /**
     * 手牌带上"沿桌边 {@code along}、地面以上 {@code y}"的一个点 —— 测试/文档用；
     * 渲染层请直接从 {@code Layout} 的 {@code PlacedTile} 取 {@code (cx, TABLE_TOP_Y + cy, cz)}。
     */
    public static Point handPoint(int seat, double along, double y) {
        double[] a = seatAnchor(seat);
        double[] in = inward(seat);
        double[] al = along(seat);
        double r = TableGeom.bandCenter();
        return new Point(
                a[0] + in[0] * (TableGeom.SEAT_R - r) + al[0] * along,
                y,
                a[1] + in[1] * (TableGeom.SEAT_R - r) + al[1] * along);
    }
}
