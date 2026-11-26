package mahjong.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 本局账本 + 预付制结算（规则 40 / 40b / 40c / 40e / 40f）。
 *
 * <p>设计（§7.4）：</p>
 * <pre>
 * 开局   ：押注 4 → 余额-4、托管+4（这 4 是预付赔付资金）
 * 打牌中 ：杠款只记账本，不动余额
 * 和牌   ：账本提交 → 按可付能力截断 + 按比例分配
 * 流局   ：账本丢弃 → 托管全额退回
 * </pre>
 */
public final class Ledger {

    /** 一笔应收/应付。 */
    public static final class Entry {
        public final Seat payer;
        public final Seat payee;
        public final int amount;
        public final String reason;

        Entry(Seat payer, Seat payee, int amount, String reason) {
            this.payer = payer;
            this.payee = payee;
            this.amount = amount;
            this.reason = reason;
        }

        @Override
        public String toString() {
            return payer + "->" + payee + " " + amount + "(" + reason + ")";
        }
    }

    /** 结算结果。 */
    public static final class Settlement {
        /** 每家实际付出的总额。 */
        public final int[] paid = new int[4];
        /** 每家实际收到的总额。 */
        public final int[] received = new int[4];
        /** 每家本应付出（截断前）。 */
        public final int[] owed = new int[4];
        /** 截断/比例分配的说明。 */
        public final List<String> notes = new ArrayList<>();

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder("结算：");
            for (Seat s : Seat.values()) {
                if (owed[s.index()] > 0 || paid[s.index()] > 0 || received[s.index()] > 0) {
                    sb.append(' ').append(s).append("[应付").append(owed[s.index()])
                      .append(" 实付").append(paid[s.index()])
                      .append(" 实收").append(received[s.index()]).append(']');
                }
            }
            for (String n : notes) {
                sb.append(" | ").append(n);
            }
            return sb.toString();
        }
    }

    private final int[] balance = new int[4];
    private final int[] escrow = new int[4];
    private final List<Entry> entries = new ArrayList<>();

    public void setBalance(Seat seat, int value) {
        balance[seat.index()] = Math.max(0, value);
    }

    public int balance(Seat seat) {
        return balance[seat.index()];
    }

    public int escrow(Seat seat) {
        return escrow[seat.index()];
    }

    /** 可用总额 = 托管 + 余额。 */
    public int total(Seat seat) {
        return balance[seat.index()] + escrow[seat.index()];
    }

    public boolean canSeatIn(Seat seat, int stake) {
        return total(seat) >= stake;
    }

    /** 入座扣押注：余额 → 托管。 */
    public void seatIn(Seat seat, int stake) {
        if (total(seat) < stake) {
            throw new IllegalStateException(seat + " 余额不足 " + stake);
        }
        balance[seat.index()] -= stake;
        escrow[seat.index()] += stake;
    }

    /** 记一笔应付（只记账，不动余额）。 */
    public void charge(Seat payer, Seat payee, int amount, String reason) {
        if (amount <= 0 || payer == payee) {
            return;
        }
        entries.add(new Entry(payer, payee, amount, reason));
    }

    public List<Entry> pendingEntries() {
        return new ArrayList<>(entries);
    }

    /** 本局作废：托管全额退回，账本清空（规则 29b）。 */
    public void voidHand() {
        for (Seat s : Seat.values()) {
            balance[s.index()] += escrow[s.index()];
            escrow[s.index()] = 0;
        }
        entries.clear();
    }

    /**
     * 提交账本：按可付能力截断、按应收比例分配、托管剩余退回。
     */
    public Settlement commit() {
        Settlement st = new Settlement();

        // 1. 按付款方分组
        List<List<Entry>> byPayer = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            byPayer.add(new ArrayList<>());
        }
        for (Entry e : entries) {
            byPayer.get(e.payer.index()).add(e);
        }

        // 2. 先把每家的可付额**快照**下来。
        //    不能边结算边取：收款方是即时入账的（下面 balance[payee] += pay[i]），
        //    先结算的人"付不出"、后结算的人却因为刚收到钱而"付得出" —— 同一笔经济关系
        //    换个座位分配结果就变了（过一手的那 10 钻会停在中间）。
        //    规则 40e 没写"可付"按哪个时点算，这里选"结算开始的那一刻"，与座位序无关。
        int[] availBySeat = new int[4];
        for (Seat s : Seat.values()) {
            availBySeat[s.index()] = escrow[s.index()] + balance[s.index()];
        }

        // 3. 逐家结算
        for (Seat payer : Seat.values()) {
            List<Entry> list = byPayer.get(payer.index());
            if (list.isEmpty()) {
                continue;
            }
            int idx = payer.index();
            int owed = 0;
            for (Entry e : list) {
                owed += e.amount;
            }
            st.owed[idx] = owed;

            int avail = availBySeat[idx];
            int[] pay;
            if (owed <= avail) {
                pay = new int[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    pay[i] = list.get(i).amount;
                }
            } else {
                pay = allocate(list, avail, owed);
                st.notes.add(payer + " 可付 " + avail + " < 应付 " + owed + "，按比例分配");
            }

            int totalPaid = 0;
            for (int i = 0; i < list.size(); i++) {
                if (pay[i] <= 0) {
                    continue;
                }
                Entry e = list.get(i);
                Seat payee = e.payee;
                balance[payee.index()] += pay[i];
                st.received[payee.index()] += pay[i];
                totalPaid += pay[i];
            }
            st.paid[idx] = totalPaid;

            // 先从托管扣，不足再扣余额
            int fromEscrow = Math.min(totalPaid, escrow[idx]);
            escrow[idx] -= fromEscrow;
            balance[idx] -= (totalPaid - fromEscrow);

            // 托管剩余退回余额
            balance[idx] += escrow[idx];
            escrow[idx] = 0;
        }

        // 3. 未参与结算的托管也退回
        for (Seat s : Seat.values()) {
            if (escrow[s.index()] > 0) {
                balance[s.index()] += escrow[s.index()];
                escrow[s.index()] = 0;
            }
        }

        entries.clear();
        return st;
    }

    /**
     * 可付不足时按应收额比例分配（规则 40f），整数用最大余数法。
     * 余数从"应收额大的"开始依次 +1；相同时按座位序保证确定性。
     */
    private static int[] allocate(List<Entry> list, int avail, int owed) {
        int n = list.size();
        int[] pay = new int[n];
        long[] floorPart = new long[n];
        double[] frac = new double[n];
        long sumFloor = 0;
        for (int i = 0; i < n; i++) {
            double exact = (double) list.get(i).amount * avail / owed;
            pay[i] = (int) Math.floor(exact);
            frac[i] = exact - pay[i];
            floorPart[i] = pay[i];
            sumFloor += pay[i];
        }
        int remain = avail - (int) sumFloor;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        final List<Entry> l = list;
        java.util.Arrays.sort(order, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                int c = Double.compare(frac[b], frac[a]);
                if (c != 0) {
                    return c;
                }
                c = Integer.compare(l.get(b).amount, l.get(a).amount);
                if (c != 0) {
                    return c;
                }
                return Integer.compare(a, b);
            }
        });
        for (int i = 0; i < remain && n > 0; i++) {
            pay[order[i % n]]++;
        }
        return pay;
    }
}
