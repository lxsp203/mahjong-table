package mahjong.core;

/**
 * 牌的编码与分段表。
 *
 * <pre>
 * kind  区间            组   组内 rank
 * 0..8                 万   0..8
 * 9..17                饼   0..8
 * 18..26               条   0..8
 * 27..30               风   0..3   (东南西北)
 * 31..33               箭   0..2   (中发白)
 * </pre>
 *
 * 注意：编码不是 suit*9+rank，因为风 4 种、箭 3 种，必须查分段表。
 */
public final class Tile {

    public static final int KIND_COUNT = 34;
    public static final int TOTAL = 136;

    public static final int SUIT_WAN = 0;
    public static final int SUIT_BING = 1;
    public static final int SUIT_TIAO = 2;
    public static final int SUIT_WIND = 3;
    public static final int SUIT_DRAGON = 4;

    /** 数字牌门的起始 kind。 */
    private static final int[] SUIT_START = {0, 9, 18};
    /** 风的起始 kind。 */
    public static final int WIND_START = 27;
    /** 箭的起始 kind。 */
    public static final int DRAGON_START = 31;

    private static final int[] SUIT = new int[KIND_COUNT];
    private static final int[] RANK = new int[KIND_COUNT];
    private static final String[] WIND_NAMES = {"东", "南", "西", "北"};
    private static final String[] DRAGON_NAMES = {"中", "发", "白"};
    private static final String[] NUMBER_NAMES = {"1", "2", "3", "4", "5", "6", "7", "8", "9"};
    private static final String[] SUIT_NAMES = {"万", "饼", "条"};

    static {
        for (int s = 0; s < 3; s++) {
            for (int r = 0; r < 9; r++) {
                int k = SUIT_START[s] + r;
                SUIT[k] = s;
                RANK[k] = r;
            }
        }
        for (int r = 0; r < 4; r++) {
            SUIT[WIND_START + r] = SUIT_WIND;
            RANK[WIND_START + r] = r;
        }
        for (int r = 0; r < 3; r++) {
            SUIT[DRAGON_START + r] = SUIT_DRAGON;
            RANK[DRAGON_START + r] = r;
        }
    }

    private Tile() {
    }

    /** 万/饼/条 = 0/1/2；风 = 3；箭 = 4。 */
    public static int suitOf(int kind) {
        return SUIT[kind];
    }

    /** 数字牌 0..8；风 0..3；箭 0..2。 */
    public static int rankOf(int kind) {
        return RANK[kind];
    }

    /** 风、箭。 */
    public static boolean isHonor(int kind) {
        return kind >= WIND_START;
    }

    /** 万、饼、条。 */
    public static boolean isNumber(int kind) {
        return kind < WIND_START;
    }

    /** 该 kind 是否可以作为一个顺子的起点（同门 rank 0..6）。 */
    public static boolean isSequenceStart(int kind) {
        return kind < WIND_START && RANK[kind] <= 6;
    }

    /** 该 kind 是否可以作为一个两面/边张搭子 i,i+1 的起点（同门 rank 0..7，如 8-9）。 */
    public static boolean isTaatsuStart(int kind) {
        return kind < WIND_START && RANK[kind] <= 7;
    }

    /** 由 门 + 组内 rank 构造 kind。 */
    public static int of(int suit, int rank) {
        if (suit < 3) {
            return SUIT_START[suit] + rank;
        }
        if (suit == SUIT_WIND) {
            return WIND_START + rank;
        }
        return DRAGON_START + rank;
    }

    public static String name(int kind) {
        int suit = SUIT[kind];
        int rank = RANK[kind];
        if (suit == SUIT_WIND) {
            return WIND_NAMES[rank];
        }
        if (suit == SUIT_DRAGON) {
            return DRAGON_NAMES[rank];
        }
        return NUMBER_NAMES[rank] + SUIT_NAMES[suit];
    }

    public static String nameOfKinds(int[] kinds) {
        StringBuilder sb = new StringBuilder();
        for (int k : kinds) {
            sb.append(name(k));
        }
        return sb.toString();
    }

    /** 一整套 136 张的 kind 列表（每种 4 张）。 */
    public static int[] fullDeck() {
        int[] deck = new int[TOTAL];
        int i = 0;
        for (int k = 0; k < KIND_COUNT; k++) {
            for (int c = 0; c < 4; c++) {
                deck[i++] = k;
            }
        }
        return deck;
    }
}
