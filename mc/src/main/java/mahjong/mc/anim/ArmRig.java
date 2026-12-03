package mahjong.mc.anim;

import mahjong.mc.layout.TableGeom;

/**
 * 第一人称手臂的纯数学（P2.1）：肩点 + 探身 + **单段直臂**瞄准 + 目标夹紧。**零 Minecraft 依赖。**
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
 * <h2>骨架：一段，没有肘</h2>
 *
 * <pre>
 *   肩 ───────────── 0.75 ───────────── 指尖
 *              （4×12×4 的一根直臂）
 * </pre>
 *
 * <p><b>MC 的 {@code PlayerModel} 就是一根 4×12×4 的直臂</b>（12 px = 0.75 格），没有上臂/前臂/
 * 手腕的分段，也没有肘。所以这里不做两段 IK：从肩点朝目标取方向，长度夹到
 * [{@link AnimTuning#ARM_MIN}, {@link AnimTuning#ARM_REACH}]，指尖就落在这条射线上。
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
     * 解出来的一条手臂：一根直的 4×12×4。
     *
     * @param shoulder  肩点（已含探身/侧移）
     * @param fingertip 指尖（手臂末端）
     * @param reachable 目标有没有落在 [0.15, 0.75] 的可达区间里
     * @param error     指尖到目标的距离（可达时 ≈0，不可达时 = 超出的部分）
     */
    public record Arm(Point shoulder, Point fingertip, boolean reachable, double error) {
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
     * 坐下后视线朝桌心的 MC 偏航角（度）。
     *
     * <p>MC yaw：0 = 南（+Z）、90 = 西（−X）、180 = 北（−Z）、270 = 东（+X）。
     * 座位名是<b>位置</b>：西家坐在 −X，朝桌心看是 +X（东），yaw 为 −90 / 270。</p>
     */
    public static float seatYaw(int seat) {
        double[] in = inward(seat);
        return (float) Math.toDegrees(Math.atan2(-in[0], in[1]));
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
     * 伸手够 {@code target}：自动算侧移后的肩点，再算这根直臂。
     *
     * <p>这是渲染层 / 输入层 hover 应该用的入口 —— 目标点必须来自当前这一帧的
     * {@code Layout}（同一份手牌顺序），不要自己另算。</p>
     */
    public static Arm reach(int seat, Point target) {
        return solve(reachShoulder(seat, target), target);
    }

    /**
     * 桌沿上的一个点：{@code r = TABLE_HALF}，再沿桌边偏移 {@code along}（正 = 左手边）。
     *
     * <p>REST 的手就落在这条线上；它比手牌带（{@link TableGeom#bandCenter()}）更靠外，
     * 也比牌心低，不会挡住立牌。</p>
     */
    public static Point edgePoint(int seat, double along, double y) {
        double[] a = seatAnchor(seat);
        double[] in = inward(seat);
        double[] al = along(seat);
        double forward = TableGeom.SEAT_R - TableGeom.TABLE_HALF;
        return new Point(
                a[0] + in[0] * forward + al[0] * along,
                y,
                a[1] + in[1] * forward + al[1] * along);
    }

    /** REST 的手：桌沿、玩家右手边、比桌面高 4 cm。 */
    public static Point restTarget(int seat) {
        return edgePoint(seat, AnimTuning.ARM_REST_ALONG, AnimTuning.ARM_REST_Y);
    }

    /**
     * REST 的手臂：浅前探 + 肩点侧移到手的那一格，手落在桌沿，而不是手牌带中心。
     *
     * <p>抓牌的 {@link #reach} 用 0.60 前探；REST 的目标本来就在桌沿（比牌心近），
     * 再探 0.60 会把手臂压到只剩 0.41 格，近景看就是一根短柱。0.30 前探时默认目标
     * 臂长约 0.73 格，接近整根小臂。</p>
     */
    public static Arm rest(int seat, Point target) {
        double lateral = Math.max(-AnimTuning.ARM_LATERAL_MAX,
                Math.min(AnimTuning.ARM_LATERAL_MAX, alongOf(seat, target)));
        return solve(shoulder(seat, lateral, AnimTuning.ARM_REST_LEAN_FORWARD,
                AnimTuning.ARM_REST_LEAN_DOWN), target);
    }

    /**
     * 给定肩点，算一根直臂：肩 → 目标方向，长度夹在 [0.15, 0.75]。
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
        Point fingertip = shoulder.plus(dir.times(clamped));
        boolean reachable = d >= AnimTuning.ARM_MIN - 1e-9 && d <= AnimTuning.ARM_REACH + 1e-9;
        return new Arm(shoulder, fingertip, reachable, fingertip.distance(target));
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
