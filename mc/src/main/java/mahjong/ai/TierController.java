package mahjong.ai;

/**
 * 动态难度（规则 48 / 49）。
 *
 * <pre>
 * 只在「1 真人 + 3 人机」桌启用；多真人桌固定高档。
 * 判定：本局和牌 = 赢，没和牌 = 输；流局不计入。
 * 连输 2 局 -> 降档；赢 1 局 -> 升档。
 * </pre>
 *
 * <p>注意：难度挂在"整桌"上而不是某个 AI 身上——三个 AI 是共享的，
 * 不可能对 A 玩家弱、对 B 玩家强（这一点在规则总表 §11 里确认过）。</p>
 */
public final class TierController {

    private Difficulty current = Difficulty.HIGH;
    private boolean enabled;
    private int lossStreak;
    private int winStreak;

    /**
     * @param enabled 是否启用动态难度（1 真人 + 3 人机时为 true）
     */
    public TierController(boolean enabled) {
        this.enabled = enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            current = Difficulty.HIGH;
            lossStreak = 0;
            winStreak = 0;
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Difficulty current() {
        return current;
    }

    public int lossStreak() {
        return lossStreak;
    }

    /**
     * 一局结束后调用。
     *
     * @param humanWon 真人是否和牌
     * @param draw     是否流局（流局不计入任何连胜/连败）
     */
    public void onHandEnd(boolean humanWon, boolean draw) {
        if (!enabled || draw) {
            return;
        }
        if (humanWon) {
            winStreak++;
            lossStreak = 0;
            current = Difficulty.HIGH;          // 赢 1 局即升档
        } else {
            lossStreak++;
            winStreak = 0;
            if (lossStreak >= 2) {
                current = Difficulty.LOW;       // 连输 2 局降档
            }
        }
    }

    @Override
    public String toString() {
        return "TierController{" + (enabled ? "on" : "off") + ", " + current
                + ", lossStreak=" + lossStreak + "}";
    }
}
