package mahjong.mc.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import mahjong.core.Seat;
import mahjong.core.Tile;
import mahjong.game.GameState;
import mahjong.game.GameState.ActionType;
import mahjong.game.GameState.Option;
import mahjong.game.Table;
import mahjong.mc.server.ServerTables;

/**
 * /mahjong —— 人用命令出牌（B1.5 的命令形式，GUI 后补）。
 *
 * <pre>
 * /mahjong discard 1m    打 1 万（也可写 /mahjong d 1m）
 * /mahjong pong          碰（响应窗口）
 * /mahjong kong          明杠（响应窗口）
 * /mahjong win           胡（自摸或点炮）
 * /mahjong pass          过
 * /mahjong info          我这一局的情况
 * </pre>
 *
 * <p>牌面写法：{@code 1m–9m} 万、{@code 1p–9p} 饼、{@code 1s–9s} 条、
 * {@code 1z–4z} 东南西北、{@code 5z–7z} 白中发。</p>
 *
 * <p>所有动作最终都走 {@link Table#act}，所以"不该你动""这张牌不在手里"之类的判断
 * 全在逻辑层，命令层只做解析和提示。</p>
 */
public final class MahjongCommand {

    private static final DynamicCommandExceptionType BAD_TILE =
            new DynamicCommandExceptionType(o -> Component.literal("看不懂这张牌：" + o));

    private static final SuggestionProvider<CommandSourceStack> DISCARDS = (ctx, builder) -> {
        Table table = tableOf(ctx);
        if (table == null || table.game() == null) {
            return builder.buildFuture();
        }
        for (Option o : table.game().options()) {
            if (o.type == ActionType.DISCARD) {
                builder.suggest(name(o.kind));
            }
        }
        return builder.buildFuture();
    };

    private MahjongCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mahjong")
                .then(Commands.literal("discard")
                        .then(Commands.argument("tile", StringArgumentType.word())
                                .suggests(DISCARDS)
                                .executes(ctx -> discard(ctx, ctx.getArgument("tile", String.class)))))
                .then(Commands.literal("d")
                        .then(Commands.argument("tile", StringArgumentType.word())
                                .suggests(DISCARDS)
                                .executes(ctx -> discard(ctx, ctx.getArgument("tile", String.class)))))
                .then(Commands.literal("pass")
                        .executes(ctx -> act(ctx, ActionType.PASS, -1)))
                .then(Commands.literal("win")
                        .executes(ctx -> act(ctx, ActionType.WIN, -1)))
                .then(Commands.literal("pong")
                        .executes(ctx -> act(ctx, ActionType.PONG, -1)))
                .then(Commands.literal("kong")
                        .executes(ctx -> act(ctx, ActionType.KONG_EXPOSED, -1)))
                .then(Commands.literal("info")
                        .executes(MahjongCommand::info)));
    }

    // ------------------------------------------------------------------

    private static int discard(CommandContext<CommandSourceStack> ctx, String text)
            throws CommandSyntaxException {
        return act(ctx, ActionType.DISCARD, parse(text));
    }

    private static int act(CommandContext<CommandSourceStack> ctx, ActionType type, int kind)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        Seat seat = table.seatOf(player.getId());
        if (seat == null) {
            ctx.getSource().sendFailure(Component.literal("没找到你的座位"));
            return 0;
        }
        GameState game = table.game();
        // 响应窗口只有一张牌可选（A6 会校验），所以这里用牌河顶上那张
        if (game != null && game.phase() == GameState.Phase.RESPONSE && type != ActionType.PASS) {
            kind = game.lastDiscardKind();
        }
        try {
            table.act(seat, type, kind);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            ctx.getSource().sendFailure(Component.literal(
                    ex.getMessage() == null ? "这个动作现在不合法" : ex.getMessage()));
            return 0;
        }
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        Seat seat = table.seatOf(player.getId());
        GameState game = table.game();
        if (seat == null || game == null) {
            ctx.getSource().sendFailure(Component.literal("还没开局"));
            return 0;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("第 ").append(table.handNumber()).append(" 局 · 你是 ").append(seat)
                .append(" · 牌墙 ").append(game.wall().remaining()).append(" 张");
        sb.append("\n手牌：").append(game.hand(seat));
        sb.append("\n现在该：").append(game.actor() == null ? "无（本局结束）" : game.actor());
        if (game.actor() == seat) {
            sb.append("\n可做：");
            for (Option o : game.options()) {
                sb.append(o).append(' ');
            }
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static Table tableOf(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        return player == null ? null : ServerTables.seatedTable(player);
    }

    // ------------------------------------------------------------------
    // 牌面写法
    // ------------------------------------------------------------------

    /** kind → "1m" / "5p" / "7z" 这种写法。 */
    public static String name(int kind) {
        int suit = Tile.suitOf(kind);
        int rank = Tile.rankOf(kind);
        if (suit == Tile.SUIT_WIND) {
            return (rank + 1) + "z";
        }
        if (suit == Tile.SUIT_DRAGON) {
            return (rank + 5) + "z";
        }
        return (rank + 1) + "mps".substring(suit, suit + 1);
    }

    /** "1m" → kind。 */
    public static int parse(String text) throws CommandSyntaxException {
        if (text.length() < 2) {
            throw BAD_TILE.create(text);
        }
        char suffix = Character.toLowerCase(text.charAt(text.length() - 1));
        int rank;
        try {
            rank = Integer.parseInt(text.substring(0, text.length() - 1));
        } catch (NumberFormatException ex) {
            throw BAD_TILE.create(text);
        }
        switch (suffix) {
            case 'm':
            case 'w':
                return number(0, rank, text);
            case 'p':
                return number(1, rank, text);
            case 's':
                return number(2, rank, text);
            case 'z':
                if (rank >= 1 && rank <= 4) {
                    return Tile.of(Tile.SUIT_WIND, rank - 1);
                }
                if (rank >= 5 && rank <= 7) {
                    return Tile.of(Tile.SUIT_DRAGON, rank - 5);
                }
                throw BAD_TILE.create(text);
            default:
                throw BAD_TILE.create(text);
        }
    }

    private static int number(int suit, int rank, String text) throws CommandSyntaxException {
        if (rank < 1 || rank > 9) {
            throw BAD_TILE.create(text);
        }
        return Tile.of(suit, rank - 1);
    }
}
