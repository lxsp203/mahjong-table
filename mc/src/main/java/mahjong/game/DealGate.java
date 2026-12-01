package mahjong.game;

/**
 * 开牌门：一局开始后，压住人类动作多少 tick（骰子 + 飞牌 + 视图包余量）。
 *
 * <p><b>为什么需要它</b>：牌局在服务端、动画在客户端。开局那一刻服务端已经在 {@code RUNNING}，
 * 但玩家屏幕上牌还在飞；不压住的话，玩家能在发牌动画里出牌，15 秒出牌计时也提前开始
 * （实机踩过，v0.5.0 修过一次）。</p>
 *
 * <p><b>为什么单独一个类</b>：这个判断以前是 {@code ServerTables} 里的一行
 * {@code PRESENT_UNTIL.put(...)}，只挂在三条开局路径中的一条上 —— 于是第 2 局起、
 * 以及 {@code /mahjong start} 都没有门。现在把"门"本身做成一个可测的小状态机
 * （{@code SelfTest [25]}），调用方只负责"开局时一定要 arm 一下"。</p>
 *
 * <p>本类只认 tick 数，不持有时钟：{@code now} 由驱动方传进来（服务端是
 * {@code level.getGameTime()}，测试是自己数）。</p>
 */
public final class DealGate {

    /** 一次开局要压多久（tick）。0 = 不压（只用于测试 / 关掉这个特性）。 */
    private final long pauseTicks;

    /** 开门到什么时候（tick）。 */
    private long until;

    /** 有没有真的开过局。没开过的时候 {@link #presenting} 必须是 false —— 桌子刚放下、局间都不算"发牌中"。 */
    private boolean armed;

    public DealGate(long pauseTicks) {
        this.pauseTicks = Math.max(0L, pauseTicks);
    }

    /** 一局刚开始：从现在起压 {@link #pauseTicks()} tick。 */
    public void onHandStart(long now) {
        this.until = now + pauseTicks;
        this.armed = true;
    }

    /** 现在还在"发牌中"吗。 */
    public boolean presenting(long now) {
        return armed && now < until;
    }

    /** 还要等几 tick（{@code <= 0} = 可以动了）。 */
    public long remaining(long now) {
        return presenting(now) ? until - now : 0L;
    }

    public long pauseTicks() {
        return pauseTicks;
    }

    public boolean isArmed() {
        return armed;
    }

    /** 散桌 / 拆桌时清掉。 */
    public void reset() {
        armed = false;
        until = 0L;
    }
}
