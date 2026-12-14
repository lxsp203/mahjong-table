package mahjong.mc.anim;

import mahjong.mc.layout.PlacedTile;

/** 飞牌和理牌共用的轨迹。保留两端完整牌位，避免落桌时牌面旋转跳变。 */
public record Motion(PlacedTile source, PlacedTile target, long startMs, long durMs, double lift,
                     double picked) {
    public Motion(PlacedTile source, PlacedTile target, long startMs, long durMs, double lift) {
        this(source, target, startMs, durMs, lift, -1);
    }

    /** 仅本机点击的出牌先提起、回带，再加速送出。其余飞牌保持原曲线。 */
    private double travel(double p) {
        return picked < 0 ? ease(p) : HandPose.smooth((p - .20) / .80);
    }

    private double pull(double p) {
        return picked < 0 ? 0 : .048 * HandPose.smooth(p / .20) * (1 - HandPose.smooth((p - .20) / .32));
    }

    public int kind() { return target.kind(); }
    public double fx() { return source.cx(); }
    public double fy() { return source.cy(); }
    public double fz() { return source.cz(); }
    public double tx() { return target.cx(); }
    public double ty() { return target.cy(); }
    public double tz() { return target.cz(); }

    public TilePose at(long now) {
        double p = progress(now);
        double flip = ease(Math.min(1, Math.max(0, (p - 0.14) / 0.8)));
        TilePose pose = TilePose.between(source.face(), source.faceDir(), target.face(), target.faceDir(),
                x(now), y(now), z(now), flip);
        if (picked <= 0) return pose;
        return new TilePose(pose.x(), pose.y(), pose.z(), pose.yaw(),
                pose.pitch() + picked * HandPose.TILT * (1 - flip));
    }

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
        double p = progress(nowMs);
        return fx() + (tx() - fx()) * travel(p)
                + (picked < 0 ? 0 : pull(p) * Math.sin(TilePose.yaw(source.face(), source.faceDir())));
    }

    public double y(long nowMs) {
        double p = progress(nowMs);
        double e = travel(p);
        double raised = Math.max(0, picked) * HandPose.RAISE * (1 - e);
        return fy() + (ty() - fy()) * e + raised + lift * Math.sin(Math.PI * p);
    }

    public double z(long nowMs) {
        double p = progress(nowMs);
        return fz() + (tz() - fz()) * travel(p)
                + (picked < 0 ? 0 : pull(p) * Math.cos(TilePose.yaw(source.face(), source.faceDir())));
    }

    /** 平滑起步、平滑收尾。 */
    public static double ease(double p) {
        return p * p * (3 - 2 * p);
    }

    /** 起点到终点的直线距离（格）。 */
    public double distance() {
        double dx = tx() - fx();
        double dy = ty() - fy();
        double dz = tz() - fz();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** 平均速度（格/秒）。 */
    public double speed() {
        return durMs <= 0 ? Double.MAX_VALUE : distance() * 1000.0 / durMs;
    }

    /** 这个终点是不是 {@code t}（用来在静态布局里把它扣掉）。 */
    public boolean endsAt(PlacedTile t) {
        return Math.abs(t.cx() - tx()) < AnimTuning.POS_EPS
                && Math.abs(t.cy() - ty()) < AnimTuning.POS_EPS
                && Math.abs(t.cz() - tz()) < AnimTuning.POS_EPS;
    }

    @Override
    public String toString() {
        return String.format("Motion(%d: %.2f,%.2f,%.2f → %.2f,%.2f,%.2f %dms)",
                kind(), fx(), fy(), fz(), tx(), ty(), tz(), durMs);
    }
}
