package mahjong.mc.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import mahjong.mc.net.TableStyleMessages;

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
 * {@code 1z–4z} 东南西北、{@code 5z–7z} 中发白。</p>
 *
 * <p>所有动作最终都走 {@link Table#act}，所以"不该你动""这张牌不在手里"之类的判断
 * 全在逻辑层，命令层只做解析和提示。</p>
 */
public final class MahjongCommand {

    private static final DynamicCommandExceptionType BAD_TILE =
            new DynamicCommandExceptionType(o -> Component.literal("看不懂这张牌：" + o));

    private static final SuggestionProvider<CommandSourceStack> DISCARDS = suggesting(ActionType.DISCARD);
    private static final SuggestionProvider<CommandSourceStack> KONG_DARK = suggesting(ActionType.KONG_CONCEALED);
    private static final SuggestionProvider<CommandSourceStack> KONG_ADD = suggesting(ActionType.KONG_ADDED);

    /** 按动作类型补全"现在能用的牌"（出牌 / 暗杠 / 补杠共用）。 */
    private static SuggestionProvider<CommandSourceStack> suggesting(ActionType type) {
        return (ctx, builder) -> {
            Table table = tableOf(ctx);
            if (table == null || table.game() == null) {
                return builder.buildFuture();
            }
            for (Option o : table.game().options()) {
                if (o.type == type) {
                    builder.suggest(name(o.kind));
                }
            }
            return builder.buildFuture();
        };
    }

    private MahjongCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("mahjong")
                .executes(MahjongCommand::help)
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
                        .executes(ctx -> act(ctx, ActionType.KONG_EXPOSED, -1))
                        .then(Commands.literal("dark")
                                .then(Commands.argument("tile", StringArgumentType.word())
                                        .suggests(KONG_DARK)
                                        .executes(ctx -> kongSelf(ctx, ActionType.KONG_CONCEALED,
                                                ctx.getArgument("tile", String.class)))))
                        .then(Commands.literal("add")
                                .then(Commands.argument("tile", StringArgumentType.word())
                                        .suggests(KONG_ADD)
                                        .executes(ctx -> kongSelf(ctx, ActionType.KONG_ADDED,
                                                ctx.getArgument("tile", String.class))))))
                .then(Commands.literal("confirm")
                        .executes(MahjongCommand::confirm))
                .then(Commands.literal("style")
                        .requires(source -> source.getEntity() instanceof ServerPlayer p && TableStyleMessages.allowed(p))
                        .executes(ctx -> TableStyleMessages.openTarget(ctx.getSource().getPlayerOrException())))
                .then(Commands.literal("start")
                        .requires(source -> source.hasPermission(2))
                        .executes(MahjongCommand::start))
                .then(Commands.literal("reset")
                        .requires(source -> source.hasPermission(2))
                        .executes(MahjongCommand::reset))
                .then(Commands.literal("leave")
                        .executes(MahjongCommand::leave))
                .then(Commands.literal("mock")
                        .requires(source -> source.hasPermission(2))
                        .executes(ctx -> mock(ctx, 3, 100))
                        .then(Commands.literal("clear").executes(MahjongCommand::mockClear))
                        .then(Commands.argument("count", IntegerArgumentType.integer(0, 3))
                                .executes(ctx -> mock(ctx, ctx.getArgument("count", Integer.class), 100))
                                .then(Commands.argument("diamonds", IntegerArgumentType.integer(4, 576))
                                        .executes(ctx -> mock(ctx,
                                                ctx.getArgument("count", Integer.class),
                                                ctx.getArgument("diamonds", Integer.class))))))
                .then(Commands.literal("info")
                        .executes(MahjongCommand::info))
                .then(Commands.literal("vkick")
                        .executes(MahjongCommand::vkick)));
    }

    // ------------------------------------------------------------------

    /** `/mahjong` 不带参数：把能用的命令摊出来（第一次玩的人最需要这个）。 */
    private static int help(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(() -> Component.literal(
                "/mahjong d 1m  出牌（Tab 补全；1m-9m 万 · 1p-9p 饼 · 1s-9s 条 · 1z-4z 东南西北 · 5z-7z 中发白）\n"
                        + "/mahjong pong | kong | win | pass   响应别人的牌\n"
                        + "/mahjong kong dark 1m / kong add 1m   自己回合暗杠 / 补杠\n"
                        + "/mahjong confirm   确认下一局（局末，30 秒不确认判离桌）\n"
                        + "/mahjong info   看手牌、托管、排队和倒计时\n"
                        + "/mahjong leave   离桌（潜行右键也行；局中会先让你确认）\n"
                        + "/mahjong style   瞄准牌桌，设置本桌外观（需要 OP 或单机房主）\n"
                        + "/mahjong start | reset   开局 / 散桌（需要 OP）"), false);
        return 1;
    }

    private static int discard(CommandContext<CommandSourceStack> ctx, String text)
            throws CommandSyntaxException {
        int kind = parse(text);
        // 先自己看一眼手牌，给一句有用的提示（而不是等逻辑层抛"手里没有这张牌"）
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table != null && table.game() != null) {
            Seat seat = table.seatOf(player.getUUID());
            GameState game = table.game();
            if (seat != null && game.phase() == GameState.Phase.SELF_ACTION
                    && game.actor() == seat && game.hand(seat).count(kind) == 0) {
                ctx.getSource().sendFailure(Component.literal(
                        "你没有 " + name(kind) + "；可以打：" + handNames(game, seat)));
                return 0;
            }
        }
        return act(ctx, ActionType.DISCARD, kind);
    }

    /** 手里能打的牌（按张数逐个列出，给错误提示和 info 用）。 */
    private static String handNames(GameState game, Seat seat) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < Tile.KIND_COUNT; k++) {
            int n = game.hand(seat).count(k);
            for (int i = 0; i < n; i++) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(name(k));
            }
        }
        return sb.toString();
    }

    private static int act(CommandContext<CommandSourceStack> ctx, ActionType type, int kind)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            ctx.getSource().sendFailure(Component.literal("没找到你的座位"));
            return 0;
        }
        int wait = ServerTables.readyIn(player);
        if (wait > 0) {
            ctx.getSource().sendFailure(Component.literal(
                    "还在发牌，等 " + ((wait + 19) / 20) + " 秒"));
            return 0;
        }
        GameState game = table.game();
        // 响应窗口只有一张牌可选（A6 会校验），所以这里用牌河顶上那张
        if (game != null && game.phase() == GameState.Phase.RESPONSE && type != ActionType.PASS) {
            kind = game.lastDiscardKind();
        }
        // 自己回合的杠：明杠不合法，暗杠/补杠要先确认是当前可选项
        if (game != null && game.phase() == GameState.Phase.SELF_ACTION && game.actor() == seat) {
            if (type == ActionType.KONG_EXPOSED) {
                ctx.getSource().sendFailure(Component.literal(
                        "自己回合请用 /mahjong kong dark <牌>（暗杠）或 /mahjong kong add <牌>（补杠）"));
                return 0;
            }
            if (type == ActionType.KONG_CONCEALED || type == ActionType.KONG_ADDED) {
                boolean allowed = false;
                for (Option o : game.options()) {
                    if (o.type == type && o.kind == kind) {
                        allowed = true;
                        break;
                    }
                }
                if (!allowed) {
                    ctx.getSource().sendFailure(Component.literal(
                            "现在不能" + (type == ActionType.KONG_CONCEALED ? "暗杠 " : "补杠 ") + name(kind)));
                    return 0;
                }
            }
        }
        try {
            // 走驱动层：发牌门、响应窗口修正、错误提示都在那一处（和输入层包是同一条路）
            return ServerTables.act(player, type, kind) ? 1 : 0;
        } catch (IllegalStateException | IllegalArgumentException ex) {
            ctx.getSource().sendFailure(Component.literal(
                    ex.getMessage() == null ? "这个动作现在不合法" : ex.getMessage()));
            return 0;
        }
    }

    private static int kongSelf(CommandContext<CommandSourceStack> ctx, ActionType type, String text)
            throws CommandSyntaxException {
        return act(ctx, type, parse(text));
    }

    private static int info(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            String queue = ServerTables.queueText(player);
            if (!queue.isEmpty()) {
                ctx.getSource().sendSuccess(() -> Component.literal(queue), false);
                return 1;
            }
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        Seat seat = table.seatOf(player.getUUID());
        if (seat == null) {
            ctx.getSource().sendFailure(Component.literal("没找到你的座位"));
            return 0;
        }
        GameState game = table.game();
        StringBuilder sb = new StringBuilder();
        if (table.handNumber() > 0) {
            sb.append("第 ").append(table.handNumber()).append(" 局 · ");
        } else {
            sb.append("还没开局 · ");
        }
        sb.append("你是 ").append(seat)
                .append(" · 模式 ").append(table.mode())
                .append(table.isScoreLocked() ? "（锁只记分）" : "")
                .append(" · 托管 ").append(ServerTables.escrow(player)).append(" 钻");
        if (game != null) {
            sb.append(" · 牌墙 ").append(game.wall().remaining()).append(" 张");
            sb.append("\n手牌：").append(handNames(game, seat));
            sb.append("\n现在该：").append(game.actor() == null ? "无（本局结束）" : game.actor());
            if (game.actor() == seat) {
                sb.append("\n可做：");
                for (Option o : game.options()) {
                    sb.append(o).append(' ');
                }
            } else if (game.phase() == GameState.Phase.ENDED) {
                sb.append("\n本局已结束 —— /mahjong confirm 确认下一局");
            }
        } else {
            sb.append("\n还没开局（20 秒筹备期，或 /mahjong start）");
        }
        int queue = ServerTables.queuePosition(player);
        if (queue > 0) {
            sb.append("\n排队第 ").append(queue).append(" 位（这一局结束后入座）");
        }
        String status = ServerTables.statusText(player);
        if (!status.isEmpty()) {
            sb.append("\n").append(status);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    /** 局末确认下一局（规则 31）。 */
    private static int confirm(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        table.confirm(player.getUUID());
        ctx.getSource().sendSuccess(() -> Component.literal(
                table.allConfirmed() ? "已确认，马上开下一局" : "已确认，等其他人"), false);
        return 1;
    }

    /** /mahjong start：跳过 20 秒筹备期 / 局间窗口，立刻开局（OP）。 */
    private static int start(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        return ServerTables.startNowByPlayer(player, table) ? 1 : 0;
    }

    /** /mahjong reset：散桌（只记分桌可以重新变成真钱桌，OP）。 */
    private static int reset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Table table = ServerTables.seatedTable(player);
        if (table == null) {
            ctx.getSource().sendFailure(Component.literal("你没坐在麻将桌上"));
            return 0;
        }
        return ServerTables.resetByPlayer(player, table) ? 1 : 0;
    }

    /** 命令版离桌（潜行右键也可以）。 */
    private static int leave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        ServerTables.leaveByCommand(player);
        return 1;
    }

    /**
     * `/mahjong mock [count] [diamonds]`：给自己这张桌子补假座位（**只在开发者服务器生效**）。
     *
     * <p>为什么要它：真钱桌要求 4 个真人（规则 41），但"真人"只是
     * {@code human=true} + 余额 ≥ 4 —— 不要求真有连接。一台机器也能把真钱桌跑通：
     * 自己坐一家，另外三家由假座位补上、AI 代打，押注/结算/退款走的是同一段代码。</p>
     */
    private static int mock(CommandContext<CommandSourceStack> ctx, int count, int diamonds)
            throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        return ServerTables.mockSeat(player, count, diamonds) > 0 ? 1 : 0;
    }

    /** `/mahjong mock clear`：清掉自己这张桌子上的假座位。 */
    private static int mockClear(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        return ServerTables.mockClear(player) > 0 ? 1 : 0;
    }

    /**
     * 开发用（V2）：把自己**从服务端踢下线**，模拟一次掉线。
     *
     * <p>服务器工作目录放 {@code .v2-kick} 才生效；正式服这条命令只会回一句"没开"。
     * 踢的是真实连接，所以客户端会走"连接丢失 → 重连 → 回原座位"那条完整路径。</p>
     */
    private static int vkick(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        if (!ServerTables.v2KickEnabled()) {
            ctx.getSource().sendFailure(Component.literal("vkick 没开（服务器工作目录放 .v2-kick）"));
            return 0;
        }
        ServerTables.devVkick(player);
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
