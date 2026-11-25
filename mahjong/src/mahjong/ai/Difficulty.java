package mahjong.ai;

/** 两档难度（规则 47）。低档 = 启发式、不算过水；高档 = 向听数牌效率 + 过水。 */
public enum Difficulty {
    /** 高档：向听数 + 有效牌 + 会算过水。 */
    HIGH,
    /** 低档：只看"留对子、留搭子、打孤张"，能胡就胡。 */
    LOW
}
