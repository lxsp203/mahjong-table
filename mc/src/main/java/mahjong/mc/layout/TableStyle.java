package mahjong.mc.layout;

import java.util.List;

/** 只存稳定的材质名，图集和渲染类型由客户端解析。 */
public record TableStyle(String table, String tile) {
    public static final TableStyle LOCAL = new TableStyle("local", "local");
    public static final TableStyle JADE = new TableStyle("rosewood", "jade");
    public static final TableStyle BLUE = new TableStyle("ebony", "blue");
    public static final TableStyle AMBER = new TableStyle("walnut", "amber");
    private static final List<TableStyle> PRESETS = List.of(JADE, BLUE, AMBER);

    public boolean valid() {
        return equals(LOCAL) || (PRESETS.stream().anyMatch(p -> p.table.equals(table))
                && PRESETS.stream().anyMatch(p -> p.tile.equals(tile)));
    }
}
