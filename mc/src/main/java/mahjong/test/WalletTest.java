package mahjong.test;

import java.util.Random;

import mahjong.economy.Wallet;

/**
 * 钱包模型自检（P0-E）：容量、装载、托管清算守恒。
 *
 * <p><b>它测不到什么</b>：{@code WalletMenu} 里"关界面时才整体写回物品 NBT"那个洞是 Minecraft
 * 的 {@code ItemStack} 胶水，离线测不了 —— 那条靠"写直达 + 持有物品引用"在结构上消掉，
 * 外加一次实机复现。这里守住的是<b>算术</b>：容量、不能负数、托管取走多少就回来多少。</p>
 */
public final class WalletTest {

    private static int checks;
    private static int failed;

    private WalletTest() {
    }

    public static void main(String[] args) {
        testCapacity();
        testFillTake();
        testEscrowConservation();
        testIndependence();

        System.out.println();
        System.out.println("钱包自检项：" + checks + "，失败：" + failed);
        if (failed > 0) {
            System.out.println("结果：失败");
            System.exit(1);
        }
        System.out.println("结果：全部通过");
    }

    // ------------------------------------------------------------------

    /** W1：一次装 1000，只能吃下 576。 */
    private static void testCapacity() {
        System.out.println("[W1] 容量：9 格 × 64 = 576");

        eq(576, Wallet.CAPACITY, "容量是 576");
        Wallet w = Wallet.empty();
        eq(424, w.fill(1000), "装 1000 -> 退回 424");
        eq(576, w.diamonds(), "钱包里 576");
        eq(0, w.free(), "没有空位了");
        check(w.isFull(), "满了");

        Wallet edge = Wallet.empty();
        eq(0, edge.fill(575), "575 全装下");
        eq(1, edge.fill(2), "再装 2 只吃下 1 张");
        eq(576, edge.diamonds(), "还是 576");
    }

    /** W2：任意 fill/take 序列，余额永远在 0..576，且等于"投入 − 取出"。 */
    private static void testFillTake() {
        System.out.println("[W2] 装载/取走：余额永远对得上");

        Wallet w = Wallet.empty();
        Random rnd = new Random(20261130L);
        int inserted = 0;
        int taken = 0;
        for (int i = 0; i < 100; i++) {
            if (rnd.nextBoolean()) {
                int amount = rnd.nextInt(150);
                int left = w.fill(amount);
                inserted += amount - left;
            } else {
                taken += w.take(rnd.nextInt(120));
            }
            check(w.diamonds() >= 0 && w.diamonds() <= Wallet.CAPACITY, "余额在 0..576（第 " + i + " 步）");
            eq(inserted - taken, w.diamonds(), "余额 = 投入 − 取出（第 " + i + " 步）");
        }
        eq(0, Wallet.of(-5).diamonds(), "负数会被夹到 0");
        eq(Wallet.CAPACITY, Wallet.of(9999).diamonds(), "超过容量会被夹到 576");
    }

    /**
     * W4：托管清算守恒 —— 入座取走 → 结算扣款 → 离桌退回，钻石不会凭空多/少。
     *
     * <p>这正是 P0-E 里"退款被界面覆盖"那条的模型面：只要模型守恒，问题就一定在
     * "写入时机 / 写到哪个物品"上，而不是算术。</p>
     */
    private static void testEscrowConservation() {
        System.out.println("[W4] 托管清算：取走多少就回来多少");

        final int stake = 4;
        Wallet wallet = Wallet.of(200);

        // 入座：整包托管
        int escrow = wallet.takeAll();
        eq(200, escrow, "入座托管 200");
        eq(0, wallet.diamonds(), "打牌期间钱包是空的");

        // 一局下来：输 4（预付押注不退）
        int paid = stake;
        escrow -= paid;
        eq(196, escrow, "结算后托管 196");

        // 离桌：按余额装回
        eq(0, wallet.fill(escrow), "196 全部装回");
        eq(196, wallet.diamonds(), "钱包余额 196");
        eq(200, wallet.diamonds() + paid, "守恒：200 = 196 + 4");

        // 赢了一局：托管可能超过钱包容量（极端倍数被截断），模型不能爆
        int big = 100000;
        Wallet small = Wallet.of(Wallet.CAPACITY);
        eq(Wallet.CAPACITY, small.takeAll(), "先把满的钱包清空");
        eq(big - Wallet.CAPACITY, small.fill(big), "极端倍数：装不下的部分要能被发现并留待处理");
        eq(Wallet.CAPACITY, small.diamonds(), "装到的就是容量上限");
    }

    /** W5：两份钱包互不影响（换包 / 多包不会把内容写串）。 */
    private static void testIndependence() {
        System.out.println("[W5] 多钱包互不影响");

        Wallet a = Wallet.of(100);
        Wallet b = Wallet.empty();
        int fromA = a.takeAll();
        b.fill(fromA);
        eq(0, a.diamonds(), "A 被取空");
        eq(100, b.diamonds(), "钱进的是 B");
        a.fill(1);
        eq(1, a.diamonds(), "再给 A 装 1，A 只有 1");
        eq(100, b.diamonds(), "B 不受影响");
    }

    // ------------------------------------------------------------------

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) {
            failed++;
            System.out.println("  [X] " + msg);
        }
    }

    private static void eq(long expected, long actual, String msg) {
        checks++;
        if (expected != actual) {
            failed++;
            System.out.println("  [X] " + msg + "（期望 " + expected + "，实际 " + actual + "）");
        }
    }
}
