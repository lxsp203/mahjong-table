package mahjong.economy;

/**
 * 钱包里的余额模型（§14 · 52）：<b>9 格 × 64 = 576，只装钻石</b>。
 *
 * <p><b>为什么单独一个模型</b>：钱的计算必须能在没有 Minecraft 的情况下验（{@code WalletTest}）。
 * 物品和界面只做"NBT ↔ 这个模型"的适配，加减法都在这里。</p>
 *
 * <p><b>与托管的关系</b>（§14 · 52b / 规则 40）：入座时把钱包里的钻石全部 {@link #takeAll()}
 * 出来记到牌桌上；离桌 / 被踢 / 停服按余额 {@link #fill(int)} 回去。所以打牌期间钱包是空的 ——
 * "钱包里一份、账本里一份"的双份窗口在结构上不存在。</p>
 *
 * <p>这个类<b>只管算术</b>：不判断"能不能坐下"（那是 {@code Ledger} 与规则 36b 的事），
 * 也不认识物品 / NBT。</p>
 */
public final class Wallet {

    /** 格数（与 {@code WalletMenu} 的一行 9 格一致）。 */
    public static final int SLOTS = 9;
    /** 每格上限。 */
    public static final int PER_SLOT = 64;
    /** 总额上限 576。 */
    public static final int CAPACITY = SLOTS * PER_SLOT;

    private int diamonds;

    private Wallet(int diamonds) {
        this.diamonds = clamp(diamonds);
    }

    /** 空钱包。 */
    public static Wallet empty() {
        return new Wallet(0);
    }

    /** 指定余额（会被夹到 0..576）。 */
    public static Wallet of(int diamonds) {
        return new Wallet(diamonds);
    }

    public int diamonds() {
        return diamonds;
    }

    /** 还能装多少。 */
    public int free() {
        return CAPACITY - diamonds;
    }

    public boolean isFull() {
        return diamonds >= CAPACITY;
    }

    /**
     * 装进去。
     *
     * @return **没装下**的数量（0 表示全装下了）
     */
    public int fill(int amount) {
        if (amount <= 0) {
            return amount;
        }
        int put = Math.min(free(), amount);
        diamonds += put;
        return amount - put;
    }

    /** 全部取走（入座托管）。返回取走的数量。 */
    public int takeAll() {
        int n = diamonds;
        diamonds = 0;
        return n;
    }

    /**
     * 取走不超过 {@code amount}（结算扣款 / 押注）。
     *
     * @return 实际取走多少（余额不足时就是剩下那点，永远不会取成负数）
     */
    public int take(int amount) {
        if (amount <= 0) {
            return 0;
        }
        int n = Math.min(diamonds, amount);
        diamonds -= n;
        return n;
    }

    /** 够不够押一注（规则 36：余额 ≥ 4）。 */
    public boolean canSeatIn(int stake) {
        return diamonds >= stake;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(CAPACITY, v));
    }

    @Override
    public String toString() {
        return "Wallet{" + diamonds + "/" + CAPACITY + "}";
    }
}
