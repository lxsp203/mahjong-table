package mahjong.mc.anim;

import mahjong.mc.layout.TableGeom;

/** 桌边角色的局部姿态。角度单位为度，位移单位为格，时长用游戏刻。 */
public final class SeatMotion {
    public enum Cue {
        REST(0, 0), WATCH(1, 14), DRAW(2, 11), PLAY(2, 13),
        ARRIVE(3, 26), GREET(4, 28), PRAISE(4, 28), TEASE(4, 26), AGAIN(4, 26),
        PONG(5, 20), KONG(6, 24), ADMIRE(7, 32), LOSS(7, 32), WIN(7, 36), STALEMATE(7, 36);
        public final int priority, duration;
        Cue(int priority, int duration) { this.priority = priority; this.duration = duration; }
        public boolean social() { return this == GREET || this == PRAISE || this == TEASE || this == AGAIN; }
    }

    public record Pose(double yaw, double pitch, double lean, double tilt, double lift) {
        public Pose mix(Pose b, double f) {
            return new Pose(yaw+(b.yaw-yaw)*f, pitch+(b.pitch-pitch)*f,
                    lean+(b.lean-lean)*f, tilt+(b.tilt-tilt)*f, lift+(b.lift-lift)*f);
        }
    }

    /** 村民由一对交叉手臂组成，女仆可分别控制两肩。女仆的角度为局部目标值。 */
    public record Arms(double weight, double right, double left, double wave, double folded) {}
    public static Arms arms(Cue cue, double age) {
        if (age <= 0 || age >= cue.duration) return new Arms(0,0,0,0,0);
        double t = age / cue.duration;
        double f = ease(t/.24)*ease((1-t)/.29);
        double reach = beat(t,.44,.36);
        return switch (cue) {
            case GREET, ARRIVE -> new Arms(f, -146, -12, -47+16*Math.sin(6*Math.PI*t), -13*reach);
            case DRAW, PLAY -> new Arms(f, -66, -14, 8, -18*reach);
            case PONG, KONG -> new Arms(f, -73, -42, 9, -25*reach);
            case PRAISE, AGAIN, WIN -> new Arms(f, -139, -139, -42+9*Math.sin(4*Math.PI*t), -23*f);
            case ADMIRE -> new Arms(f, -52, -52, -16, -9*f);
            case TEASE, LOSS, STALEMATE -> new Arms(f, -37, -37, 21, 10*reach);
            default -> new Arms(0,0,0,0,0);
        };
    }

    private SeatMotion() {}

    /** 从本座转向另一座或牌河最新落点。-1 指向人，-2 指向副露区。 */
    public static double heading(int seat, int target, int river) {
        if (target < 0 || target > 3) return 0;
        double[] eye = TableGeom.seatAnchor(seat), at = TableGeom.seatAnchor(target);
        if (river >= 0) {
            int slot = Math.min(TableGeom.RIVER_CAP-1, river);
            double r = TableGeom.RIVER_IN + slot / TableGeom.RIVER_COLS * TableGeom.RIVER_ROW_STEP
                    + TableGeom.TILE_H / 2;
            double x = (slot % TableGeom.RIVER_COLS - (TableGeom.RIVER_COLS-1) * .5) * TableGeom.RIVER_COL_STEP;
            var left = ArmRig.along(target);
            at[0] = at[0] * r / TableGeom.SEAT_R + left[0]*x;
            at[1] = at[1] * r / TableGeom.SEAT_R + left[1]*x;
        } else if (river == -2) {
            at[0] *= TableGeom.meldCenter() / TableGeom.SEAT_R;
            at[1] *= TableGeom.meldCenter() / TableGeom.SEAT_R;
        } else if (target == seat) return 0;
        double angle = Math.toDegrees(Math.atan2(eye[0]-at[0], at[1]-eye[1])) - ArmRig.seatYaw(seat);
        return Math.IEEEremainder(angle, 360);
    }

    private static double ease(double x) {
        x = Math.min(1, Math.max(0, x));
        return x*x*(3-2*x);
    }
    private static double beat(double t, double center, double width) {
        return ease(1 - Math.abs(t-center)/width);
    }
    private static double hop(double t, double start, double end) {
        double p = (t-start)/(end-start);
        return p > 0 && p < 1 ? 4*p*(1-p) : 0;
    }

    /** 人物视线先到，身体随后。女仆侧倾并行礼，村民抱臂探身、摆头。 */
    public static Pose sample(Cue cue, boolean maid, double age, double clock, double face, double landing) {
        double breath = Math.sin(clock*.087);
        Pose rest = new Pose(2.3*Math.sin(clock*.041), (maid ? 4 : 9)+1.6*breath, .65*breath,
                maid ? .85*Math.sin(clock*.062) : 0, 0);
        if (age <= 0 || age >= cue.duration) return rest;
        double t = age / cue.duration;
        double in = ease(age/4), out = ease((cue.duration-age)/6);
        double nod = beat(t,.34,.21) + .68*beat(t,.66,.17);
        double shake = Math.sin(4*Math.PI*t);
        double dip = beat(t,.43,.36);
        double yaw = face, pitch = 1, lean = 0, tilt = 0, lift = 0;
        switch (cue) {
            case ARRIVE, GREET -> {
                pitch = maid ? 12*beat(t,.23,.22)-5 : 15*nod;
                lean = maid ? 8*beat(t,.24,.23) : 3*nod;
                tilt = maid ? -4*beat(t,.72,.24) : 0;
            }
            case WATCH, PLAY -> {
                double follow = ease((age-1)/6);
                yaw += (landing-face)*follow;
                pitch = 2+follow*(cue == Cue.PLAY ? 22 : 14);
                lean = (cue == Cue.PLAY ? 7 : 3)*dip;
                tilt = maid ? 2.8*dip : 0;
            }
            case DRAW -> { yaw = -13; pitch = 27; lean = 5*dip; tilt = maid ? -3*dip : 0; }
            case PONG, KONG -> {
                double follow = ease((t-.23)/.42);
                yaw *= 1-follow;
                pitch = -6+31*follow;
                lean = (cue == Cue.KONG ? 10 : 7)*beat(t,.54,.35);
                tilt = maid ? -5*dip : 0;
                if (cue == Cue.KONG) lift = (maid ? .07 : .035)*hop(t,.12,.46);
            }
            case WIN, PRAISE, AGAIN -> {
                pitch = -7 + (maid ? 13 : 19)*nod;
                lean = (maid ? 5 : 3)*nod - 3*dip;
                tilt = maid ? 5*shake : 0;
                if (maid) lift = (cue == Cue.WIN ? .14 : .055)*(hop(t,.13,.43)+.6*hop(t,.48,.73));
                else yaw += 9*Math.sin(2*Math.PI*t);
            }
            case ADMIRE -> { pitch = 12*nod; lean = 4*nod; tilt = maid ? 5*dip : 0; }
            case TEASE, STALEMATE, LOSS -> {
                yaw += (maid ? 7 : 15)*shake;
                pitch = (cue == Cue.TEASE ? 4 : 17)*dip;
                tilt = maid ? 7*dip : 0;
                lean = cue == Cue.TEASE ? -4*dip : 6*dip;
            }
            default -> { return rest; }
        }
        return rest.mix(new Pose(yaw,pitch,lean,tilt,lift), in*out);
    }
}
