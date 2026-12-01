package mahjong.mc.anim;

import mahjong.mc.layout.PlacedTile;

/**
 * 一张牌从 A 飞到 B（C1）。
 *
 * <p>和 {@code DealPlan.Flight} 是同一个形状，只是多了一个开始时刻：发牌动画是"开局后第 n tick"，
 * 局中动画是"收到这条事件的那一刻"。两者都由渲染器按<b>墙钟</b>插值（坑 #28：别用 gameTime）。</p>
 *
 * @param kind  牌面（用<b>终点</b>那张的；摸牌时它能让牌在飞的过程中翻到正确的一面）
 * @param face  正面朝向（同上）
 * @param fx    起点 x（相对桌心）
 * @param fy    起点 y（0 = 桌面上表面）
 * @param fz    起点 z
 * @param tx    终点 x
 * @param ty    终点 y
 * @param tz    终点 z
 * @param w     宽（终点那张的尺寸）
 * @param h     高
 * @param d     厚
 * @param startMs 开始时刻（客户端墙钟，毫秒）
 * @param durMs   时长（毫秒）
 * @param lift    飞行途中额外抬高的格数
 */
public record Motion(int kind, PlacedTile.Face face,
                     double fx, double fy, double fz,
                     double tx, double ty, double tz,
                     double w, double h, double d,
                     long startMs, long durMs, double lift) {

    /** 0..1 的线性进度。 */
    public double progress(long nowMs) {
        if (durMs <= 0) {
            return 1;
        }
        double p = (nowMs - startMs) / (double) durMs;
        return p < 0 ? 0 : (p > 1 ? 1 : p);
    }

    /** 播完了没有。 */
    public boolean done(long nowMs) {
        return nowMs >= startMs + durMs;
    }

    /** 当前该画在哪：smoothstep + 抛物线抬升。 */
    public double x(long nowMs) {
        double e = ease(progress(nowMs));
        return fx + (tx - fx) * e;
    }

    public double y(long nowMs) {
        double p = progress(nowMs);
        double e = ease(p);
        return fy + (ty - fy) * e + lift * Math.sin(Math.PI * e);
    }

    public double z(long nowMs) {
        double e = ease(progress(nowMs));
        return fz + (tz - fz) * e;
    }

    /** 平滑起步、平滑收尾。 */
    public static double ease(double p) {
        return p * p * (3 - 2 * p);
    }

    /** 起点到终点的直线距离（格）。 */
    public double distance() {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 平均速度（格/秒）。 */
    public double speed() {
        return durMs <= 0 ? Double.MAX_VALUE : distance() * 1000.0 / durMs;
    }

    /** 这个终点是不是 {@code t}（用来在静态布局里把它扣掉）。 */
    public boolean endsAt(PlacedTile t) {
        return Math.abs(t.cx() - tx) < AnimTuning.POS_EPS
                && Math.abs(t.cy() - ty) < AnimTuning.POS_EPS
                && Math.abs(t.cz() - tz) < AnimTuning.POS_EPS;
    }

    @Override
    public String toString() {
        return String.format("Motion(%d: %.2f,%.2f,%.2f → %.2f,%.2f,%.2f %dms)",
                kind, fx, fy, fz, tx, ty, tz, durMs);
    }
}
