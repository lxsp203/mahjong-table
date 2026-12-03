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
 * <p><b>牌不归这里管</b>：点击时 {@code ServerboundAction} 发出去，服务端动作后
 * {@code Animator} 收到 {@code DISCARD} 事件，牌从手牌带飞到牌河。这里只负责手的三段姿势，
 * 所以"松手"和"牌起飞"之间允许有一步网络延迟；两者都从牌心出发，视觉上接得住。</p>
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
