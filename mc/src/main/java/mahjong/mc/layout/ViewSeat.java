package mahjong.mc.layout;

/**
 * 站在桌子哪一侧 = 看哪一家的手牌。
 *
 * <p><b>纯数学</b>，服务端和客户端共用同一份，免得两边各写一个"我按坐标算座位"的公式
 * 而结果不一样（那会变成"服务端发给你东家的牌、客户端却把西家点亮"这种最难查的错位）。</p>
 *
 * <p>坐标约定和 {@link Layout} 一致：原点 = 桌心，<b>+X 东、+Z 南、−X 西、−Z 北</b>。
 * 取绝对值大的那个轴，所以站位斜着也能归到最近的一家。</p>
 *
 * <p><b>B1.3 的临时语义</b>：还没有入座（B1.4），所以"你站哪边就看哪家"。
 * B1.4 之后改成"你坐哪个座位"。</p>
 */
public final class ViewSeat {

    private ViewSeat() {
    }

    /**
     * @param dx 玩家相对桌心的 x（东为正）
     * @param dz 玩家相对桌心的 z（南为正）
     * @return 座位下标：0=東 1=南 2=西 3=北
     */
    public static int of(double dx, double dz) {
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? 0 : 2;
        }
        return dz >= 0 ? 1 : 3;
    }
}
