package mahjong.mc.anim;

import mahjong.mc.layout.PlacedTile;

/** 和牌推倒。底棱沿桌布滑向摊牌位，牌身绕底棱倾倒，保持尺寸恒定。 */
public record PushMotion(int kind, PlacedTile.Face fromFace, PlacedTile.Face toFace,
                         double fx, double fy, double fz,
                         double tx, double ty, double tz,
                         double fw, double fh, double fd,
                         double tw, double th, double td,
                         int fromDir, int toDir, long startMs, long durMs) {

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

    public PlacedTile source() {
        return new PlacedTile(kind, fx, fy, fz, fw, fh, fd, fromFace,
                fromFace.isHorizontal() ? PlacedTile.Zone.HAND : PlacedTile.Zone.RIVER, fromDir);
    }

    public TilePose at(long nowMs) {
        double p = progress(nowMs);
        double slide = ease(p);
        if (!fromFace.isHorizontal()) {
            // 点炮的和牌张来自牌河，保持正面朝上，飞到高亮位。
            return TilePose.between(fromFace, fromDir, toFace, toDir,
                    fx + (tx - fx) * slide, fy + (ty - fy) * slide + 0.13 * Math.sin(Math.PI * p),
                    fz + (tz - fz) * slide, slide);
        }
        double angle = p * p * Math.PI / 2;
        double yaw = TilePose.yaw(fromFace, fromDir);
        double sin = Math.sin(angle), cos = Math.cos(angle);
        double halfH = fh / 2, halfT = th / 2;
        double offset = halfT * cos - halfH * sin - (halfT - (halfT + halfH) * slide);
        return new TilePose(fx + (tx - fx) * slide + Math.sin(yaw) * offset,
                halfH * cos + halfT * sin + (ty - halfT) * slide,
                fz + (tz - fz) * slide + Math.cos(yaw) * offset, yaw, -angle);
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
