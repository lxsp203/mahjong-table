package mahjong.core;

/**
 * 座位。固定为 东 → 南 → 西 → 北（下家是顺时针的下一位）。
 *
 * <p>规则 25/27：座位名固定、庄家可变；首局由"桌子东侧座位"（EAST）做庄。</p>
 */
public enum Seat {
    EAST(0, "东"),
    SOUTH(1, "南"),
    WEST(2, "西"),
    NORTH(3, "北");

    private final int index;
    private final String label;

    Seat(int index, String label) {
        this.index = index;
        this.label = label;
    }

    public int index() {
        return index;
    }

    public String label() {
        return label;
    }

    /** 下家（东→南→西→北）。 */
    public Seat next() {
        return values()[(index + 1) & 3];
    }

    /** 上家。 */
    public Seat prev() {
        return values()[(index + 3) & 3];
    }

    public static Seat of(int index) {
        return values()[index & 3];
    }

    /**
     * 从 from 出发、按 东→南→西→北 走到 to 需要几步（1..3）。
     * 用于响应窗口"从打出者的下家起算座次"。
     */
    public static int stepFrom(Seat from, Seat to) {
        return (to.index - from.index + 4) & 3;
    }

    /** from 的第 step 个下家（step 1..3）。 */
    public static Seat after(Seat from, int step) {
        return values()[(from.index + step) & 3];
    }

    @Override
    public String toString() {
        return label;
    }
}
