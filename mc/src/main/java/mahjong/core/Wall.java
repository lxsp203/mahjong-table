package mahjong.core;

import java.util.Random;

/**
 * 牌墙：正常摸头、杠摸尾（规则 16）。
 *
 * <p>摸空即流局（规则 29d）——但<b>本类不自动触发流局</b>，
 * {@link #isEmpty()} 为真时由状态机决定「此刻是否需要摸牌」。</p>
 */
public final class Wall {

    private final int[] tiles;
    private int head;
    private int tail;

    public Wall(long seed) {
        this(new Random(seed));
    }

    public Wall(Random rnd) {
        tiles = Tile.fullDeck();
        // Fisher-Yates
        for (int i = tiles.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            int t = tiles[i];
            tiles[i] = tiles[j];
            tiles[j] = t;
        }
        head = 0;
        tail = tiles.length - 1;
    }

    /** 这副牌墙初始有多少张（正常是 136，测试可能更少）。 */
    public int initialSize() {
        return tiles.length;
    }

    public int remaining() {
        return tail - head + 1;
    }

    public boolean isEmpty() {
        return remaining() <= 0;
    }

    /**
     * 已经从牌尾（杠补牌）取走几张。
     *
     * <p>视觉层用它把"尾端的缺口"画在正确的一端：{@code remaining} 只说明还剩几张，
     * 分不清是牌头被吃掉还是牌尾被吃掉。{@code drawHead} / {@code deal} 不影响它。</p>
     */
    public int tailDrawn() {
        return tiles.length - 1 - tail;
    }

    /** 从牌头摸一张。 */
    public int drawHead() {
        if (isEmpty()) {
            throw new IllegalStateException("牌墙已空，不能摸牌");
        }
        return tiles[head++];
    }

    /**
     * 从牌尾摸一张（杠的补牌）。
     *
     * <p>规则 16 说"摸头、杠摸尾"；§13 · 51c 定为"与摸牌方向相反的另一端（开牌墩的上家侧）"。
     * 本类的序列约定是<b>从开牌墩起沿出牌方向的环序</b>，所以数组末尾正好就是那个"另一端"
     * —— 这里不是临时实现，方向是对的。开牌墩落在墙上哪一墩由骰子定，那是渲染层的事
     * （{@code Layout.wall} / {@code DealPlan}），本类不需要知道。</p>
     */
    public int drawTail() {
        if (isEmpty()) {
            throw new IllegalStateException("牌墙已空，不能补牌");
        }
        return tiles[tail--];
    }

    /** 发牌：不消耗头尾指针，按序发 count 张（只用于开局）。 */
    public int[] deal(int count) {
        if (remaining() < count) {
            throw new IllegalStateException("牌墙不够发牌");
        }
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            out[i] = tiles[head++];
        }
        return out;
    }

    /**
     * 直接构造一副已知的牌墙（测试用）。
     * 前 count 张按给定顺序排在牌头。
     */
    public static Wall seeded(long seed) {
        return new Wall(seed);
    }

    /** 用指定的牌序列构造牌墙（摸按数组顺序，杠摸从末尾）。 */
    public static Wall fromSequence(int[] sequence) {
        return new Wall(sequence, 0);
    }

    private Wall(int[] sequence, int unusedMarker) {
        this.tiles = sequence.clone();
        this.head = 0;
        this.tail = tiles.length - 1;
    }
}
