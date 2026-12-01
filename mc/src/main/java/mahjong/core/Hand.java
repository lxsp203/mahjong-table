package mahjong.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一家的牌：暗牌（按 kind 计数）+ 副露列表。
 *
 * <p><b>核心不变量（规则 17）</b>：等待态 {@code 暗牌张数 + 副露实际张数 = 13 + 杠数}；
 * 和牌态 {@code = 14 + 杠数}。</p>
 */
public final class Hand {

    private final int[] counts = new int[Tile.KIND_COUNT];
    private final List<Meld> melds = new ArrayList<>();
    /**
     * 规则 14：已经放弃过的补杠，按牌种记。
     * <p>一种牌只有 4 张，碰走 3 张就只可能有一个碰，所以按 kind 记不会串。</p>
     */
    private final Set<Integer> declinedAddedKongs = new HashSet<>();

    public int count(int kind) {
        return counts[kind];
    }

    /**
     * 内部计数数组 —— <b>只读</b>，调用方不得修改（A7）。
     *
     * <p>包内可见：规则内核（{@link WinChecker} / {@link Scorer} / {@link Shanten}）自己用，
     * 省掉每次判牌的拷贝。要改就先用 {@link #countsCopy()} 拿一份副本 ——
     * 以前 {@code WinChecker} 临时改这个数组，中途抛异常就把别人的手牌改坏了。</p>
     */
    int[] counts() {
        return counts;
    }

    /** 计数数组的副本，可以随便改。 */
    public int[] countsCopy() {
        return counts.clone();
    }

    public void add(int kind) {
        if (kind < 0 || kind >= Tile.KIND_COUNT) {
            throw new IllegalArgumentException("牌面越界：" + kind);
        }
        if (counts[kind] >= 4) {
            throw new IllegalStateException("同一张牌超过 4 张：" + Tile.name(kind));
        }
        counts[kind]++;
    }

    public void remove(int kind) {
        if (kind < 0 || kind >= Tile.KIND_COUNT) {
            throw new IllegalArgumentException("牌面越界：" + kind);
        }
        if (counts[kind] <= 0) {
            throw new IllegalStateException("手里没有这张牌：" + Tile.name(kind));
        }
        counts[kind]--;
    }

    public int concealedTiles() {
        int n = 0;
        for (int c : counts) {
            n += c;
        }
        return n;
    }

    public List<Meld> melds() {
        return Collections.unmodifiableList(melds);
    }

    public void addMeld(Meld meld) {
        melds.add(meld);
    }

    /** 补杠用：把某个碰升级成杠。 */
    public void upgradePongToKong(int kind) {
        for (int i = 0; i < melds.size(); i++) {
            Meld m = melds.get(i);
            if (m.type() == Meld.Type.PONG && m.tileKind() == kind) {
                melds.set(i, Meld.kongAdded(kind, m.from(), null));
                return;
            }
        }
        throw new IllegalStateException("没有可补杠的碰：" + Tile.name(kind));
    }

    public boolean hasPong(int kind) {
        for (Meld m : melds) {
            if (m.type() == Meld.Type.PONG && m.tileKind() == kind) {
                return true;
            }
        }
        return false;
    }

    public int meldCount() {
        return melds.size();
    }

    public int kongCount() {
        int n = 0;
        for (Meld m : melds) {
            if (m.isKong()) {
                n++;
            }
        }
        return n;
    }

    /** 凑成 4 组面子，暗牌里还需要的组数。 */
    public int needConcealedMelds() {
        return 4 - melds.size();
    }

    /** 是否门清：无碰、无明杠、无补杠（暗杠不破坏）。 */
    public boolean isConcealedHand() {
        for (Meld m : melds) {
            if (m.breaksConcealedHand()) {
                return false;
            }
        }
        return true;
    }

    // ---- 副露动作可行性 ----

    /** 碰：手里恰好能凑出 3 张（含 3 张时也允许，见实现备注）。 */
    public boolean canPong(int kind) {
        return counts[kind] >= 2;
    }

    /** 明杠：手里有 3 张，别人打出第 4 张。 */
    public boolean canKongExposed(int kind) {
        return counts[kind] == 3;
    }

    /** 暗杠：手里 4 张相同。 */
    public boolean canKongConcealed(int kind) {
        return counts[kind] == 4;
    }

    /** 补杠候选：已碰过、手里还有第 4 张，且没有放弃过（规则 14）。 */
    public List<Integer> addedKongCandidates() {
        List<Integer> out = new ArrayList<>();
        for (Meld m : melds) {
            int kind = m.tileKind();
            if (m.type() == Meld.Type.PONG && canKongAdded(kind)) {
                out.add(kind);
            }
        }
        return out;
    }

    /**
     * 这一种牌现在能不能补杠：已碰过 + 手里还有第 4 张 + 没在规则 14 下放弃过。
     *
     * <p>{@link #addedKongCandidates()} 与 {@code GameState} 的动作校验共用这一份判断 ——
     * "界面上不给你点"和"服务端拒绝你"必须是同一条规则。</p>
     */
    public boolean canKongAdded(int kind) {
        return kind >= 0 && kind < Tile.KIND_COUNT
                && counts[kind] >= 1
                && hasPong(kind)
                && !declinedAddedKongs.contains(kind);
    }

    /** 规则 14：本回合放弃了这张碰的补杠，之后永久不再提供。 */
    public void declineAddedKong(int kind) {
        declinedAddedKongs.add(kind);
    }

    public Hand copy() {
        Hand h = new Hand();
        System.arraycopy(counts, 0, h.counts, 0, counts.length);
        h.melds.addAll(melds);
        h.declinedAddedKongs.addAll(declinedAddedKongs);
        return h;
    }

    /** 所有牌（暗牌 + 副露 + 杠里的 4 张），用于清一色/字一色判定。 */
    public int[] allTiles() {
        List<Integer> list = new ArrayList<>();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            for (int i = 0; i < counts[k]; i++) {
                list.add(k);
            }
        }
        for (Meld m : melds) {
            for (int i = 0; i < m.tileCount(); i++) {
                list.add(m.tileKind());
            }
        }
        int[] arr = new int[list.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }

    /** 调试用：形如 "1万2万 + [碰东]" */
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            for (int i = 0; i < counts[k]; i++) {
                sb.append(Tile.name(k));
            }
        }
        if (!melds.isEmpty()) {
            sb.append(" + ").append(melds);
        }
        return sb.toString();
    }

    /** 从字符串构造（"123万" 这种简写不支持，只支持逐张写）。 */
    public static Hand of(int... kinds) {
        Hand h = new Hand();
        for (int k : kinds) {
            h.add(k);
        }
        return h;
    }
}
