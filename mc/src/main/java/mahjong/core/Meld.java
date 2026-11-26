package mahjong.core;

/**
 * 一组副露：碰 / 明杠 / 暗杠 / 补杠。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>12  明杠：别人打出第 4 张</li>
 *   <li>12b 补杠：已碰 + 自己摸到第 4 张</li>
 *   <li>13  暗杠：自己摸到第 4 张</li>
 *   <li>11  碰：别人打出第 3 张</li>
 * </ul>
 *
 * <p>暗杠不破坏门清（规则 66/§8.2）。</p>
 */
public final class Meld {

    public enum Type {
        /** 碰：3 张。 */
        PONG,
        /** 明杠：别人打出的第 4 张。 */
        KONG_EXPOSED,
        /** 暗杠：自己摸到第 4 张。 */
        KONG_CONCEALED,
        /** 补杠：碰过之后自己摸到第 4 张。 */
        KONG_ADDED
    }

    private final Type type;
    private final int tileKind;
    /** 来源座位；暗杠为 null（自己摸的）。 */
    private final Seat from;

    private Meld(Type type, int tileKind, Seat from) {
        this.type = type;
        this.tileKind = tileKind;
        this.from = from;
    }

    public static Meld pong(int kind, Seat from) {
        return new Meld(Type.PONG, kind, from);
    }

    public static Meld kongExposed(int kind, Seat from) {
        return new Meld(Type.KONG_EXPOSED, kind, from);
    }

    public static Meld kongConcealed(int kind, Seat self) {
        return new Meld(Type.KONG_CONCEALED, kind, self);
    }

    public static Meld kongAdded(int kind, Seat originalFrom, Seat self) {
        return new Meld(Type.KONG_ADDED, kind, originalFrom == null ? self : originalFrom);
    }

    public Type type() {
        return type;
    }

    public int tileKind() {
        return tileKind;
    }

    public Seat from() {
        return from;
    }

    public boolean isKong() {
        return type != Type.PONG;
    }

    /** 实际占用的牌张数：碰 3，杠 4。 */
    public int tileCount() {
        return isKong() ? 4 : 3;
    }

    /**
     * 是否在别人眼里"露出过牌"。
     * 暗杠不计（门清保留）；但结算时自己的牌型判定仍按 4 张计入。
     */
    public boolean isRevealedToOthers() {
        return type != Type.KONG_CONCEALED;
    }

    /** 是否破坏门清（碰 / 明杠 / 补杠）。 */
    public boolean breaksConcealedHand() {
        return type != Type.KONG_CONCEALED;
    }

    /** 杠款的付款方：明杠=打牌者，补杠=当初打出碰牌者，暗杠=null（3 家均摊）。 */
    public Seat kongPayer() {
        if (type == Type.KONG_CONCEALED) {
            return null;
        }
        return from;
    }

    @Override
    public String toString() {
        String t;
        switch (type) {
            case PONG: t = "碰"; break;
            case KONG_EXPOSED: t = "明杠"; break;
            case KONG_CONCEALED: t = "暗杠"; break;
            default: t = "补杠"; break;
        }
        return t + Tile.name(tileKind);
    }
}
