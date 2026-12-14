package mahjong.mc.anim;

/**
 * P2.4a：点击出牌时，手的时间线（**纯 Java，零 Minecraft 依赖**）。
 *
 * <pre>
 *   HOVER（牌上方 ARM_HOVER_LIFT）
 *     │  THROW_GRAB_MS   落下去，指尖到牌心（抓）
 *     ▼
 *   CARD
 *     │  THROW_PUSH_MS   朝桌心前送 THROW_PUSH_INWARD
 *     ▼
 *   PUSH
 *     │  THROW_RETURN_MS 回桌沿 REST
 *     ▼
 *   REST
 * </pre>
 *
 * <p>点击后先用 {@link #pose} 落手，服务端确认后切换到 {@link #follow} 采样实际飞牌。</p>
 *
 * <p>时间线是确定的、可断言的：{@link #pose} 在任意毫秒返回一个目标点，
 * {@code AnimTest [A11]} 验三段的端点、总时长和边界。</p>
 */
public final class ArmThrow {

    /** 手的阶段。 */
    public enum Phase {
        /** 从悬停上方落到牌心。 */
        GRAB,
        /** 抓住牌、朝桌心前送。 */
        PUSH,
        /** 松手，回 REST。 */
        RETURN,
        /** 已经结束。 */
        DONE
    }

    /** 某一时刻的手部目标。 */
    public record Pose(Phase phase, ArmRig.Point target) {
    }

    private ArmThrow() {
    }

    /** 总时长（毫秒）。 */
    public static int totalMs() {
        return AnimTuning.THROW_GRAB_MS + AnimTuning.THROW_PUSH_MS
                + AnimTuning.THROW_RETURN_MS;
    }

    /**
     * 点击后第 {@code elapsedMs} 毫秒，手该瞄哪里。
     *
     * @param seat      座位
     * @param card      被点的牌的牌心（桌心坐标，y 相对地面）
     * @param elapsedMs 从点击起经过的毫秒；&lt;=0 视为开始
     */
    public static Pose pose(int seat, ArmRig.Point card, long elapsedMs) {
        ArmRig.Point hover = new ArmRig.Point(
                card.x(), card.y() + AnimTuning.ARM_HOVER_LIFT, card.z());
        if (elapsedMs <= 0) {
            return new Pose(Phase.GRAB, hover);
        }
        if (elapsedMs < AnimTuning.THROW_GRAB_MS) {
            return new Pose(Phase.GRAB, lerp(hover, card, ease(
                    elapsedMs / (double) AnimTuning.THROW_GRAB_MS)));
        }
        long pushElapsed = elapsedMs - AnimTuning.THROW_GRAB_MS;
        ArmRig.Point push = pushTarget(seat, card);
        if (pushElapsed < AnimTuning.THROW_PUSH_MS) {
            return new Pose(Phase.PUSH, lerp(card, push, ease(
                    pushElapsed / (double) AnimTuning.THROW_PUSH_MS)));
        }
        long returnElapsed = pushElapsed - AnimTuning.THROW_PUSH_MS;
        ArmRig.Point rest = ArmRig.restTarget(seat);
        if (returnElapsed < AnimTuning.THROW_RETURN_MS) {
            return new Pose(Phase.RETURN, lerp(push, rest, ease(
                    returnElapsed / (double) AnimTuning.THROW_RETURN_MS)));
        }
        return new Pose(Phase.DONE, rest);
    }

    /** 指尖与牌共用前段轨迹，送出后脱手，剩余行程由牌独立完成。 */
    public static Pose follow(int seat, ArmRig.Point card, Motion flight, long now) {
        long elapsed = now - flight.startMs();
        if (elapsed < 0) return pose(seat, card, Math.max(0, elapsed + AnimTuning.THROW_GRAB_MS));
        long held = heldMs(flight);
        long sample = flight.startMs() + Math.min(held, elapsed);
        ArmRig.Point tip = new ArmRig.Point(flight.x(sample),
                mahjong.mc.layout.TableGeom.TABLE_TOP_Y + flight.y(sample), flight.z(sample));
        if (elapsed <= held) return new Pose(Phase.PUSH, tip);
        double t = (elapsed - held) / (double) AnimTuning.THROW_RETURN_MS;
        ArmRig.Point rest = ArmRig.restTarget(seat);
        return t >= 1 ? new Pose(Phase.DONE, rest) : new Pose(Phase.RETURN, lerp(tip, rest, ease(t)));
    }

    /** 确认后手随牌运动，过了加速段便松手。 */
    static long heldMs(Motion flight) {
        return Math.min(AnimTuning.THROW_PUSH_MS, Math.round(flight.durMs() * .46));
    }

    /** 前送的终点：从牌心朝桌心 {@link AnimTuning#THROW_PUSH_INWARD}，略微抬起。 */
    public static ArmRig.Point pushTarget(int seat, ArmRig.Point card) {
        double[] in = ArmRig.inward(seat);
        return new ArmRig.Point(
                card.x() + in[0] * AnimTuning.THROW_PUSH_INWARD,
                card.y() + AnimTuning.THROW_PUSH_UP,
                card.z() + in[1] * AnimTuning.THROW_PUSH_INWARD);
    }

    /** 平滑起步/收尾（和 {@link Motion#ease} 同一条曲线）。 */
    static double ease(double t) {
        double p = t < 0 ? 0 : Math.min(1, t);
        return p * p * (3 - 2 * p);
    }

    static ArmRig.Point lerp(ArmRig.Point a, ArmRig.Point b, double t) {
        return new ArmRig.Point(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t);
    }
}
