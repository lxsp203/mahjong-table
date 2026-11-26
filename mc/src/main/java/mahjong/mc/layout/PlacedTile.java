package mahjong.mc.layout;

/**
 * 桌面上的一张牌：一个**轴对齐盒子**。
 *
 * <p>因为牌桌是正方形、四个座位在正东南西北，所以<strong>所有牌都是轴对齐的</strong> ——
 * 不需要任何四元数，渲染器只要照 {@code cx/cy/cz} 和 {@code sx/sy/sz} 摆一个盒子，
 * 再把正面贴图贴到 {@link #face} 指定的那一面即可。这条约束消掉了整类旋转 bug。</p>
 *
 * @param kind 牌 id（0..33）。{@code -1} 表示<b>看不见正面</b>（别人的暗牌、牌墙），渲染成牌背
 * @param cx   中心 x（相对桌心）
 * @param cy   中心 y（{@code 0} = 桌面上表面）
 * @param cz   中心 z（相对桌心）
 * @param sx   宽（x 方向尺寸）
 * @param sy   高（y 方向尺寸）
 * @param sz   厚（z 方向尺寸）
 * @param face 牌<b>正面</b>朝哪个世界方向
 * @param zone    属于哪个区
 * @param faceDir 牌面顶部朝向（0=+X 东 / 1=+Z 南 / 2=−X 西 / 3=−Z 北）。
 *                只对平放的牌（{@code face = UP}）有意义：它决定贴图怎么转才能让主人读正。
 *                **几何仍然轴对齐**，这个值只转贴图，不转盒子。
 */
public record PlacedTile(
        int kind,
        double cx, double cy, double cz,
        double sx, double sy, double sz,
        Face face,
        Zone zone,
        int faceDir) {

    /** 牌正面朝向的世界方向。 */
    public enum Face {
        /** 朝上（躺在桌上，正面朝天）。 */
        UP,
        /** 朝下（牌背朝天）。 */
        DOWN,
        /** 正面朝 +X。 */
        EAST,
        /** 正面朝 −X。 */
        WEST,
        /** 正面朝 +Z。 */
        SOUTH,
        /** 正面朝 −Z。 */
        NORTH;

        /** 该朝向是否水平（立着的牌）。 */
        public boolean isHorizontal() {
            return this != UP && this != DOWN;
        }
    }

    /** 所在区域。 */
    public enum Zone {
        /** 牌墙。 */
        WALL,
        /** 牌河。 */
        RIVER,
        /** 暗手牌。 */
        HAND,
        /** 副露（碰/杠）。 */
        MELD
    }

    /** 是否看得见牌面。 */
    public boolean revealed() {
        return kind >= 0 && face != Face.DOWN;
    }

    // ---- AABB ----

    public double minX() {
        return cx - sx / 2;
    }

    public double maxX() {
        return cx + sx / 2;
    }

    public double minY() {
        return cy - sy / 2;
    }

    public double maxY() {
        return cy + sy / 2;
    }

    public double minZ() {
        return cz - sz / 2;
    }

    public double maxZ() {
        return cz + sz / 2;
    }

    /**
     * 两个盒子是否有<b>正体积</b>相交（贴边不算重叠）。
     *
     * @param eps 容差：小于这个量的相交视为贴边
     */
    public boolean intersects(PlacedTile o, double eps) {
        return minX() < o.maxX() - eps && o.minX() < maxX() - eps
                && minY() < o.maxY() - eps && o.minY() < maxY() - eps
                && minZ() < o.maxZ() - eps && o.minZ() < maxZ() - eps;
    }

    @Override
    public String toString() {
        return String.format("%s#%d(%.3f,%.3f,%.3f)", zone, kind, cx, cy, cz);
    }
}
