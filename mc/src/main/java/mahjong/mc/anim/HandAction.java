package mahjong.mc.anim;

import mahjong.mc.anim.ArmRig.Point;
import mahjong.mc.anim.ArmRig.Side;
import mahjong.mc.layout.Layout;
import mahjong.mc.layout.PlacedTile;
import mahjong.mc.layout.PlacedTile.Zone;
import mahjong.mc.layout.TableGeom;

import static mahjong.mc.anim.HandPose.*;

/** 只观察座位可见的动画。用飞牌的时间戳驱动动作，不额外延迟操作或发送事件。 */
public final class HandAction {
    private HandAction() {}

    public record Grab(PlacedTile tile, Side side, long start, HandPose from, double amount) {
        public HandPose sample(int seat, Motion flight, long now) {
            if (flight == null || !flight.source().equals(tile) || now < flight.startMs()) {
                if (now - start >= AnimTuning.GRAB_TIMEOUT_MS) return null;
                HandPose contact = near(seat, side, raised(tile, amount), .105, .065, .28);
                return from.mix(contact, smooth((now - start) / (double) AnimTuning.THROW_GRAB_MS));
            }
            long held = ArmThrow.heldMs(flight);
            long elapsed = now - flight.startMs();
            TilePose position = flight.at(flight.startMs() + Math.min(elapsed, held));
            double extension = smooth(elapsed / (double) held);
            HandPose contact = near(seat, side, position, .105 - .02 * extension, .065,
                    .28 - .46 * extension);
            if (elapsed <= held) return contact;
            double p = (elapsed - held) / (double) AnimTuning.THROW_RETURN_MS;
            if (p >= 1) return null;
            // 手腕惯性多送一点，再从牌面上方收回。
            double arc = Math.sin(Math.PI * p);
            HandPose back = contact.mix(tucked(seat, side), smooth(p));
            return new HandPose(back.tip().plus(local(seat, side.sign() * .06 * arc, .065 * arc,
                    -.12 * arc * (1 - p))), back.roll() - side.sign() * .1 * arc);
        }
    }

    public static HandPose automatic(int seat, Side side, Frame frame) {
        long now = frame.ms();
        int dir = (seat + 2) & 3;
        PushMotion pick = null;
        double best = Double.POSITIVE_INFINITY;
        for (PushMotion push : frame.pushes()) {
            if (push.toDir() != dir || push.fromFace() != Layout.outward(seat)) continue;
            double left = ArmRig.alongOf(seat, new Point(push.fx(), 0, push.fz()));
            double cost = Math.abs(left - side.sign() * .39);
            if (cost < best) {
                best = cost;
                pick = push;
            }
        }
        if (pick != null) {
            double p = pick.progress(now);
            Point tile = near(seat, side, pick.at(now), .13 - p * .043, .095 - p * .045, 0).tip();
            double along = ArmRig.alongOf(seat, tile);
            // 牌少时两手夹住牌组两侧，避免追最后一张时交叉。
            double adjust = side.sign() * Math.max(0, .20 - along * side.sign());
            return new HandPose(tile.plus(local(seat, adjust, 0, 0)), side.sign() * (.10 + .45 * p));
        }
        Motion draw = null;
        Motion meld = null;
        for (Motion m : frame.motions()) {
            if (m.target().zone() == Zone.MELD && m.target().faceDir() == dir
                    && m.source().zone() != Zone.MELD) {
                if (meld == null || m.startMs() > meld.startMs()) meld = m;
            }
            if (m.source().zone() == Zone.WALL && m.target().zone() == Zone.HAND
                    && m.target().face() == Layout.outward(seat)) draw = m;
        }
        if (meld != null) {
            // 一只手在副露位扶牌，另一只手从手牌带推送。
            double p = smooth(meld.progress(now));
            double left = ArmRig.alongOf(seat, new Point(meld.tx(), 0, meld.tz()));
            boolean guide = left * side.sign() >= 0;
            double x = guide ? left + side.sign() * .08 : side.sign() * (.32 - .18 * p);
            return new HandPose(local(seat, x, 1.14 - .11 * p,
                    TableGeom.bandCenter() + .13 - (guide ? .20 : .10) * p),
                    side.sign() * (.12 + .32 * p));
        }
        if (draw == null || side != Side.RIGHT || now < draw.startMs()) return null;
        // 远处由飞牌自己运动，只在靠近手牌带后接住，防止手臂伸到对家。
        double p = draw.progress(now);
        TilePose tile = draw.at(now);
        Point dest = new Point(draw.tx(), 0, draw.tz());
        double slot = ArmRig.alongOf(seat, dest);
        HandPose reach = new HandPose(local(seat, slot - .08, 1.19, TableGeom.bandCenter() - .17), -.26);
        double gap = Math.hypot(tile.x() - draw.tx(), tile.z() - draw.tz());
        HandPose catchPose = near(seat, side, tile, .11, .065, .10);
        catchPose = new HandPose(catchPose.tip().plus(local(seat, -.075, 0, 0)), catchPose.roll());
        return reach.mix(catchPose,
                smooth((.45 - gap) / .32) * smooth((p - .5) / .26));
    }
}
