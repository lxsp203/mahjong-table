package mahjong.game;

/**
 * 一条提示该走哪个通道（E · 聊天栏静音）。
 *
 * <p><b>为什么要有这个枚举</b>：以前驱动层和 {@code ServerTables} 里所有话都走同一个出口
 * {@code displayClientMessage(..., false)}，也就是聊天栏。一局下来会刷 6–8 行，结算战报
 * 三行直接把牌桌盖住（实机截图）。但那些话里真正"必须留在聊天栏"的只有两类：
 * <b>玩家主动敲的命令的回执</b>和<b>报错</b>。其余都是状态变化（入座、退款、排队），
 * 更适合一闪而过的 toast；而"轮到你/还剩 N 秒"本来就该是行动条。</p>
 *
 * <p><b>为什么放在 {@code mahjong.game}</b>：它是驱动层产出的东西，必须能被
 * {@code TableDriverTest} 离线断言（"一局下来 CHAT 条数 = 0"这条验收线就是靠它）。
 * 放 MC 层就测不到了 —— 这和 {@code SeatView} 放在同一个包是同一个理由。</p>
 *
 * <p><b>四个通道的分工</b>：</p>
 * <table border="1">
 *   <caption>通道语义</caption>
 *   <tr><th>通道</th><th>放什么</th><th>在哪显示</th></tr>
 *   <tr><td>{@link #CHAT}</td><td>命令回执 + 报错</td><td>聊天栏（唯一合法出口）</td></tr>
 *   <tr><td>{@link #ACTION_BAR}</td><td>短状态：轮到你 / 还剩 N 秒 / 还在发牌</td><td>物品栏上方一行</td></tr>
 *   <tr><td>{@link #TOAST}</td><td>状态变化：入座 / 离桌 / 退款 / 排队 / 重连</td><td>右上角弹 2.5 秒</td></tr>
 *   <tr><td>{@link #BANNER}</td><td>大事件：开局 / 和牌 / 流局</td><td>屏幕中央大标题 1.5 秒</td></tr>
 * </table>
 *
 * <p><b>判据（照着问三句）</b>：玩家自己敲命令才看得到吗？→ CHAT。
 * 是"出错了/做不了"吗？→ CHAT。是"每秒都会变的状态"吗？→ ACTION_BAR。
 * 剩下的一律 TOAST；只有"一局开始/结束"这种才升级成 BANNER。</p>
 */
public enum NoticeKind {

    /** 命令回执 + 报错。<b>唯一允许写聊天栏的通道。</b> */
    CHAT,

    /** 一行短状态，物品栏上方（原版的 action bar）。 */
    ACTION_BAR,

    /** 右上角弹一下：入座 / 离桌 / 退款 / 排队 / 重连。 */
    TOAST,

    /** 中央大标题：开局 / 和牌 / 流局。 */
    BANNER;

    /** 这条提示要不要发网络包（{@code CHAT} / {@code ACTION_BAR} 用原版机制就够）。 */
    public boolean needsPacket() {
        return this == TOAST || this == BANNER;
    }
}
