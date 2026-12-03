package mahjong.mc.anim;

import mahjong.mc.layout.PlacedTile;

/**
 * P2.4b：和牌推倒时**一张牌**从立到平的动画（纯 Java，零 Minecraft 依赖）。
 *
 * <p>和 {@link Motion} 的区别：{@link Motion} 只有"终点尺寸"，飞行中的牌一直是终点那张的大小；
 * 推倒需要**起止两种尺寸/朝向** —— 立牌 {@code (TILE_W, TILE_H, TILE_T)}，平牌
 * {@code (TILE_W, TILE_T, TILE_H)}。所以单独一个 record，不把 {@code Motion} 改复杂。</p>
 *
 * <p>几何用**尺寸插值**而不是旋转：牌桌是轴对齐的，盒子从"高而薄"压到"矮而深"，
 * 顶面始终朝上；视觉上是牌倒伏，不需要给每个盒子加四元数（那会动整个渲染器）。
 * 每张牌的 {@code startMs} 错开 {@link AnimTuning#PUSH_STAGGER_MS}，整手是一道波浪。</p>
 *
 * @param kind     牌面（用终点那张的）
 * @param fromFace 立着时的正面朝向（玩家外侧）
 * @param toFace   推倒后的正面朝向（UP）
 * @param fx/fy/fz 起点中心（桌心坐标，y 相对桌面）
 * @param tx/ty/tz 终点中心
 * @param fw/fh/fd 起点尺寸（立牌）
 * @param tw/th/td 终点尺寸（平牌）
 * @param startMs  开始时刻（客户端墙钟）
 * @param durMs    时长
 */
public record PushMotion(int kind, PlacedTile.Face fromFace, PlacedTile.Face toFace,
                         double fx, double fy, double fz,
                         double tx, double ty, double tz,
                         double fw, double fh, double fd,
                         double tw, double th, double td,
                         long startMs, long durMs) {

    /** 0..1 的线性进度。 */
    public double progress(long nowMs) {
        if (durMs <= 0) {
            return 1;
        }
        double p = (nowMs - startMs) / (double) durMs;
        return p < 0 ? 0 : (p > 1 ? 1 : p);
    }

    public boolean started(long nowMs) {
        return nowMs >= startMs;
    }

    public boolean done(long nowMs) {
        return nowMs >= startMs + durMs;
    }

    /** 当前中心与尺寸。 */
    public double x(long nowMs) {
        return fx + (tx - fx) * ease(progress(nowMs));
    }

    public double y(long nowMs) {
        return fy + (ty - fy) * ease(progress(nowMs));
    }

    public double z(long nowMs) {
        return fz + (tz - fz) * ease(progress(nowMs));
    }

    public double w(long nowMs) {
        return fw + (tw - fw) * ease(progress(nowMs));
    }

    public double h(long nowMs) {
        return fh + (th - fh) * ease(progress(nowMs));
    }

    public double d(long nowMs) {
        return fd + (td - fd) * ease(progress(nowMs));
    }

    /** 还没开始时，静态层要画的那张**立牌**（起点尺寸/朝向）。 */
    public PlacedTile source() {
        return new PlacedTile(kind, fx, fy, fz, fw, fh, fd,
                fromFace, PlacedTile.Zone.HAND, 0);
    }

    /** 正在倒的那张（尺寸在起止之间插值，正面用平放后的朝向）。 */
    public PlacedTile at(long nowMs) {
        return new PlacedTile(kind, x(nowMs), y(nowMs), z(nowMs),
                w(nowMs), h(nowMs), d(nowMs), toFace, PlacedTile.Zone.HAND, 0);
    }

    /** 终点是不是 {@code t}（用来在静态层里扣掉平放后的那张）。 */
    public boolean endsAt(PlacedTile t) {
        return Math.abs(t.cx() - tx) < AnimTuning.POS_EPS
                && Math.abs(t.cy() - ty) < AnimTuning.POS_EPS
                && Math.abs(t.cz() - tz) < AnimTuning.POS_EPS;
    }

    static double ease(double p) {
        return p * p * (3 - 2 * p);
    }

    @Override
    public String toString() {
        return String.format("Push(%d: %.2f,%.2f,%.2f → %.2f,%.2f,%.2f +%dms)",
                kind, fx, fy, fz, tx, ty, tz, startMs);
    }
}
