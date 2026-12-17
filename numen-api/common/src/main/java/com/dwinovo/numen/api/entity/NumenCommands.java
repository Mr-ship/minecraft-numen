package com.dwinovo.numen.api.entity;

import com.dwinovo.numen.api.agent.scope.Handle;
import com.dwinovo.numen.api.data.ModLanguageData.Keys;
import com.dwinovo.numen.api.network.payload.ClientUiActionPayload;
import com.dwinovo.numen.api.network.payload.TokenOrderPayload;
import com.dwinovo.numen.mcp.server.McpToken;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.dwinovo.numen.api.network.NumenNetwork;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The server-side {@code /numen} command tree: the players' verbs. Her own functions are
 * not here — they are the Lua API ({@code sdk.ApiRegistry}), off the MC command tree. The verbs whose work
 * is on the caller's own computer ({@code settings}, {@code debug}, {@code token}) are parsed here and carried
 * out there: the server fires a payload back at the caller ({@link ClientUiActionPayload},
 * {@link TokenOrderPayload}).
 *
 * <pre>
 *   /numen settings                  open the settings GUI on the caller's client
 *   /numen debug                     toggle debug mode (the caller's chat UI shows text unfiltered)
 *   /numen token create &lt;brain|channel&gt; [all|&lt;companion&gt;] [&lt;days&gt;]
 *                                    issue an external brain token on the caller's computer: shown once, copied
 *                                    to the clipboard; a name with spaces or non-ASCII letters goes in quotes
 *   /numen token list                list the caller's tokens
 *   /numen token revoke &lt;id&gt;         revoke one; sessions using it are disconnected
 *   /numen drive &lt;companion&gt; &lt;program&gt; (op) run a Lua program as her, through the same entry as her own;
 *                                    a name with spaces or non-ASCII letters goes in quotes
 * </pre>
 *
 * 召唤、下线、删除、权限设置、答复征询在面板与卡片上做,不在这棵树里。
 *
 * <h2>只给玩家</h2>
 * 她作为一个玩家也在 MC 的指令树上,行首带 {@code /} 的一行就是以她的身份在这棵树上执行。{@code /numen} 这个根只给
 * 不是她的来源({@link #FOR_PLAYERS}),一处定下,挂在它下面的每一格都随之(见 {@link #graft}):原版的补全、
 * {@code help}、解析都按 {@code requires} 过滤,她看不见、用不了设置、令牌、drive 这些,{@code /numen …} 对她就是
 * "服务器不让你用"。{@code /execute as 她 run numen …} 也进不来:
 * Brigadier 解析时按发指令的人查 {@code requires}。
 */
@com.dwinovo.numen.api.Internal
public final class NumenCommands {

    /** {@code /numen} 这个根。 */
    public static final String ROOT = "numen";
    /** 来源不是她(玩家、控制台、命令方块):这棵树只给他们。 */
    private static final Predicate<CommandSourceStack> FOR_PLAYERS =
            source -> !(source.getEntity() instanceof NumenPlayer);

    /** 谁开了"UI 文本不过滤直出"的调试模式。 */
    private static final java.util.Set<java.util.UUID> DEBUG_TEXT = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 插件经 {@link com.dwinovo.numen.api.NumenApi#command} 挂的指令:{@code /numen} 的根每次被读都按这张表现算,撤回即时生效。 */
    private static final List<LiteralArgumentBuilder<CommandSourceStack>> PLUGGED =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** 现行的 {@code /numen} 根(服务器每建一棵指令树换一个);插件登记时用它查有没有撞名。 */
    private static volatile Root live;

    private NumenCommands() {}

    /**
     * 登记一格插件的指令。返回撤回它的句柄:撤掉后这一格从 {@code /numen} 下消失(服务器重发指令树之后玩家的补全也跟着变,见 {@link #resend})。
     *
     * @throws IllegalStateException 和 {@code /numen} 下现有的一格或另一个插件的一格撞名
     */
    public static Handle plug(LiteralArgumentBuilder<CommandSourceStack> verb) {
        synchronized (PLUGGED) {
            Root root = live;
            if (root != null) {
                root.requireFree(verb.getLiteral());
            }
            PLUGGED.add(verb);
        }
        return Handle.once(() -> PLUGGED.remove(verb));
    }

    /**
     * 登记变了之后,把现行的指令树重发给在线的每位玩家(客户端的补全是服务器发的那一份拷贝)。树本身不用重建:{@link Root} 每次被读
     * 都按 {@link #PLUGGED} 现算。
     */
    public static void resend(net.minecraft.server.MinecraftServer server) {
        for (net.minecraft.server.level.ServerPlayer player : server.getPlayerList().getPlayers()) {
            server.getCommands().sendCommands(player);
        }
    }

    /**
     * {@code /numen} 这个根:固定的几格照常挂在它下面,插件的几格不挂,每次被读时从 {@link #PLUGGED} 现建(同一个登记同一个节点,
     * 缓存着)——Brigadier 的树只能加子节点、不能删,撤回要即时生效,所以插件的那几格不放进树里,放在这张表里。
     */
    private static final class Root extends com.mojang.brigadier.tree.LiteralCommandNode<CommandSourceStack> {

        private final java.util.Map<LiteralArgumentBuilder<CommandSourceStack>, CommandNode<CommandSourceStack>> built =
                new java.util.IdentityHashMap<>();

        Root() {
            super(ROOT, null, FOR_PLAYERS, null, null, false);
        }

        private synchronized List<CommandNode<CommandSourceStack>> plugged() {
            List<CommandNode<CommandSourceStack>> out = new java.util.ArrayList<>();
            built.keySet().retainAll(PLUGGED);
            for (LiteralArgumentBuilder<CommandSourceStack> verb : PLUGGED) {
                out.add(built.computeIfAbsent(verb, LiteralArgumentBuilder::build));
            }
            return out;
        }

        /** 固定的一格;没有是 null。 */
        CommandNode<CommandSourceStack> fixed(String literal) {
            return super.getChild(literal);
        }

        void requireFree(String literal) {
            if (fixed(literal) != null || PLUGGED.stream().anyMatch(v -> v.getLiteral().equals(literal))) {
                throw new IllegalStateException("/" + ROOT + " " + literal + " is registered twice");
            }
        }

        @Override
        public java.util.Collection<CommandNode<CommandSourceStack>> getChildren() {
            List<CommandNode<CommandSourceStack>> out = new java.util.ArrayList<>(super.getChildren());
            out.addAll(plugged());
            return out;
        }

        @Override
        public CommandNode<CommandSourceStack> getChild(String name) {
            CommandNode<CommandSourceStack> own = super.getChild(name);
            return own != null ? own : plugged().stream().filter(n -> n.getName().equals(name)).findFirst().orElse(null);
        }

        @Override
        public java.util.Collection<? extends CommandNode<CommandSourceStack>> getRelevantNodes(
                com.mojang.brigadier.StringReader input) {
            String text = input.getRemaining();
            int space = text.indexOf(' ');
            String word = space < 0 ? text : text.substring(0, space);
            CommandNode<CommandSourceStack> node = getChild(word);
            return node == null ? List.of() : List.of(node);
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        graft(dispatcher, Commands.literal("settings")
                .executes(ctx -> clientAction(ctx, ClientUiActionPayload.Action.OPEN_SETTINGS)));
        graft(dispatcher, Commands.literal("debug").executes(NumenCommands::toggleDebugText));
        graft(dispatcher, tokenCommand());
        graft(dispatcher, affinityCommand());
        graft(dispatcher, tuneCommand());
        graft(dispatcher, Commands.literal("drive").requires(source -> com.dwinovo.numen.api.platform.Services.permissions().isGameMaster(source))
                .then(Commands.argument("companion", StringArgumentType.string())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(companionsHere(ctx.getSource())
                                .map(body -> StringArgumentType.escapeIfRequired(body.getName().getString())), builder))
                        .then(Commands.argument("program", StringArgumentType.greedyString())
                                .executes(NumenCommands::drive))));
        // 插件的几格不在这里挂,见 Root;建树时就撞名的照旧在这里说清
        Root root = (Root) dispatcher.getRoot().getChild(ROOT);
        synchronized (PLUGGED) {
            for (LiteralArgumentBuilder<CommandSourceStack> verb : PLUGGED) {
                if (root.fixed(verb.getLiteral()) != null) {
                    throw new IllegalStateException("/" + ROOT + " " + verb.getLiteral() + " is registered twice");
                }
            }
            live = root;
        }
    }

    /**
     * 往 {@code /numen} 下挂一格。根由第一次挂的这一刻建出来,带着它的观众({@link #FOR_PLAYERS}):Brigadier 合并同名节点
     * 时留下先来的那一个的 {@code requires},所以根只在这里建。同名的一格已经在了就抛出:Brigadier 会把同名的两格悄悄
     * 并成一格,哪条管理指令与谁撞了,在服务器建指令树时就说清。
     */
    public static void graft(CommandDispatcher<CommandSourceStack> dispatcher,
                             LiteralArgumentBuilder<CommandSourceStack> node) {
        CommandNode<CommandSourceStack> root = dispatcher.getRoot().getChild(ROOT);
        if (root == null) {
            root = new Root();
            dispatcher.getRoot().addChild(root);
        }
        if (root.getChild(node.getLiteral()) != null) {
            throw new IllegalStateException("/" + ROOT + " " + node.getLiteral() + " is registered twice");
        }
        root.addChild(node.build());
    }

    /**
     * {@code /numen drive <同伴> <Lua 程序>}:管理员以她的身份在服务端跑一段 Lua 程序,和她自己写的程序同一个入口
     * ({@link com.dwinovo.numen.api.program.ServerPrograms})——读参数、权限层、执行、等她派的活收尾、回执都一样,回执说给发指令的人听。
     *
     * <p>这条 drive 自己正在执行:原版把一条指令执行当中调起的另一条排到它之后,程序要是在这里执行,它里面的原版指令要等这条
     * drive 跑完才跑。所以交给服务器的任务队列,等这条 drive 执行完再跑。
     */
    private static int drive(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack caller = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "companion");
        List<NumenPlayer> named = companionsHere(caller).filter(body -> body.getName().getString().equals(name)).toList();
        if (named.size() != 1) {
            caller.sendFailure(named.isEmpty() ? Component.translatable(Keys.COMMAND_NO_COMPANION_HERE, name)
                    : Component.translatable(Keys.COMMAND_SEVERAL_NAMED, named.size(), name));
            return 0;
        }
        NumenPlayer her = named.get(0);
        String program = StringArgumentType.getString(ctx, "program");
        MinecraftServer server = caller.getServer();
        server.tell(new TickTask(server.getTickCount(), () -> com.dwinovo.numen.api.program.ServerPrograms.launch(her,
                "drive", program, com.dwinovo.numen.api.seat.ServerSeats.transport(),
                receipt -> report(caller, her, receipt))));
        return 1;
    }

    /**
     * 此刻在场的同伴,不论主人是谁:drive 是服主的调试入口。名字用字符串参数(中文名加引号),不用原版的玩家参数——
     * 那一个只认 16 个字符以内的英文名。
     */
    private static java.util.stream.Stream<NumenPlayer> companionsHere(CommandSourceStack source) {
        return source.getServer().getPlayerList().getPlayers().stream()
                .filter(player -> player instanceof NumenPlayer)
                .map(player -> (NumenPlayer) player);
    }

    /** 那段程序的回执,说给发 drive 的人听。 */
    private static void report(CommandSourceStack caller, NumenPlayer her, String resultJson) {
        JsonObject result = JsonParser.parseString(resultJson).getAsJsonObject();
        Component said = Component.literal(her.getName().getString() + ": " + result.get("message").getAsString());
        if (result.get("success").getAsBoolean()) {
            caller.sendSuccess(() -> said, false);
        } else {
            caller.sendFailure(said);
        }
    }

    /** {@code /numen debug}:翻转调试模式,主人的客户端聊天 UI 切到不过滤直出。 */
    private static int toggleDebugText(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer caller = ctx.getSource().getPlayerOrException();
        boolean on = DEBUG_TEXT.add(caller.getUUID());
        if (!on) {
            DEBUG_TEXT.remove(caller.getUUID());
        }
        NumenNetwork.sendToPlayer(caller, new ClientUiActionPayload(on
                ? ClientUiActionPayload.Action.DEBUG_TEXT_ON
                : ClientUiActionPayload.Action.DEBUG_TEXT_OFF));
        ctx.getSource().sendSuccess(() -> Component.translatable(on ? Keys.DEBUG_ON : Keys.DEBUG_OFF), false);
        return 1;
    }

    private static int clientAction(CommandContext<CommandSourceStack> ctx,
                                    ClientUiActionPayload.Action action)
            throws CommandSyntaxException {
        ServerPlayer caller = ctx.getSource().getPlayerOrException();
        NumenNetwork.sendToPlayer(caller, new ClientUiActionPayload(action));
        return 1;
    }

    // ==================== 外部大脑的令牌 ====================

    /** 令牌管哪几只:名下全部。 */
    private static final String ALL = "all";

    /**
     * {@code /numen token}:这里只解析——哪种身份({@link McpToken.Role} 的每一种一格)、管哪几只、几天——解析好的
     * 结果送回发令人的客户端去做({@link TokenOrderPayload}):令牌库在他的电脑上,明文不经过服务器。
     */
    private static LiteralArgumentBuilder<CommandSourceStack> tokenCommand() {
        LiteralArgumentBuilder<CommandSourceStack> create = Commands.literal("create");
        for (McpToken.Role role : McpToken.Role.values()) {
            create.then(Commands.literal(role.name().toLowerCase(Locale.ROOT))
                    .executes(ctx -> issueToken(ctx, role, false, 0))
                    .then(lasting(Commands.literal(ALL), role, false))
                    .then(lasting(Commands.argument("companion", StringArgumentType.string())
                            .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                    companionsOf(ctx.getSource()).map(StringArgumentType::escapeIfRequired), builder)),
                            role, true)));
        }
        return Commands.literal("token")
                .then(create)
                .then(Commands.literal("list").executes(ctx -> tokenOrder(ctx, new TokenOrderPayload.Order.Mine())))
                .then(Commands.literal("revoke").then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> tokenOrder(ctx,
                                new TokenOrderPayload.Order.Revoke(StringArgumentType.getString(ctx, "id"))))));
    }

    /** 管哪几只的那一格:到这里为止是不过期的,后面可以跟天数。 */
    private static <T extends ArgumentBuilder<CommandSourceStack, T>> T lasting(T scope, McpToken.Role role,
                                                                                boolean named) {
        return scope.executes(ctx -> issueToken(ctx, role, named, 0))
                .then(Commands.argument("days", IntegerArgumentType.integer(1))
                        .executes(ctx -> issueToken(ctx, role, named, IntegerArgumentType.getInteger(ctx, "days"))));
    }

    /** 发令人名下同伴的名字(登出着的也算);发令的不是玩家就没有。 */
    private static java.util.stream.Stream<String> companionsOf(CommandSourceStack source) {
        ServerPlayer owner = source.getPlayer();
        return owner == null ? java.util.stream.Stream.empty()
                : CompanionRegistry.get(source.getServer()).ownedBy(owner.getUUID()).stream()
                        .map(entry -> entry.getValue().name());
    }

    private static int issueToken(CommandContext<CommandSourceStack> ctx, McpToken.Role role, boolean named, int days)
            throws CommandSyntaxException {
        ServerPlayer owner = ctx.getSource().getPlayerOrException();
        List<UUID> only = List.of();
        if (named) {
            String name = StringArgumentType.getString(ctx, "companion");
            only = Companions.idsByName(owner.getServer(), owner.getUUID(), name);
            if (only.isEmpty()) {
                ctx.getSource().sendFailure(Component.translatable(Keys.COMMAND_NO_SUCH_COMPANION, name));
                return 0;
            }
        }
        return tokenOrder(ctx, new TokenOrderPayload.Order.Create(role, only, days));
    }

    private static int tokenOrder(CommandContext<CommandSourceStack> ctx, TokenOrderPayload.Order order)
            throws CommandSyntaxException {
        NumenNetwork.sendToPlayer(ctx.getSource().getPlayerOrException(), new TokenOrderPayload(order));
        return 1;
    }

    // ==================== 多人独立好感度与心愿面板命令 ====================

    private static LiteralArgumentBuilder<CommandSourceStack> affinityCommand() {
        return Commands.literal("affinity")
                .then(Commands.literal("board")
                        .executes(ctx -> clientAction(ctx, ClientUiActionPayload.Action.TOGGLE_AFFINITY_BOARD)))
                .then(Commands.argument("companion", StringArgumentType.string())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                companionsHere(ctx.getSource())
                                        .map(body -> StringArgumentType.escapeIfRequired(body.getName().getString())),
                                builder))
                        .executes(ctx -> showAffinity(ctx, null))
                        .then(Commands.literal("player")
                                .then(Commands.argument("targetPlayer", StringArgumentType.string())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                                onlineRealPlayers(ctx.getSource()), builder))
                                        .executes(ctx -> showAffinity(ctx, StringArgumentType.getString(ctx, "targetPlayer")))))
                        .then(Commands.literal("set")
                                .requires(source -> com.dwinovo.numen.api.platform.Services.permissions().isGameMaster(source))
                                .then(Commands.argument("score", IntegerArgumentType.integer(
                                        com.dwinovo.numen.api.affinity.CompanionAffinity.MIN_SCORE,
                                        com.dwinovo.numen.api.affinity.CompanionAffinity.MAX_SCORE))
                                        .executes(ctx -> setAffinity(ctx, null)))
                                .then(Commands.argument("targetPlayer", StringArgumentType.string())
                                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                                onlineRealPlayers(ctx.getSource()), builder))
                                        .then(Commands.argument("score", IntegerArgumentType.integer(
                                                com.dwinovo.numen.api.affinity.CompanionAffinity.MIN_SCORE,
                                                com.dwinovo.numen.api.affinity.CompanionAffinity.MAX_SCORE))
                                                .executes(ctx -> setAffinity(ctx, StringArgumentType.getString(ctx, "targetPlayer")))))));
    }

    private static java.util.stream.Stream<String> onlineRealPlayers(CommandSourceStack source) {
        return source.getServer().getPlayerList().getPlayers().stream()
                .filter(p -> !(p instanceof NumenPlayer))
                .map(p -> StringArgumentType.escapeIfRequired(p.getGameProfile().getName()));
    }

    private static NumenPlayer resolveOnlineCompanion(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack caller = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "companion");
        List<NumenPlayer> pool = companionsHere(caller).toList();
        List<NumenPlayer> exact = pool.stream().filter(b -> b.getName().getString().equals(name)).toList();
        List<NumenPlayer> matched = !exact.isEmpty() ? exact
                : pool.stream().filter(b -> b.getName().getString().equalsIgnoreCase(name)).toList();
        if (matched.size() != 1) {
            caller.sendFailure(matched.isEmpty() ? Component.translatable(Keys.COMMAND_NO_COMPANION_HERE, name)
                    : Component.translatable(Keys.COMMAND_SEVERAL_NAMED, matched.size(), name));
            return null;
        }
        return matched.get(0);
    }

    private record PlayerTarget(UUID uuid, String name, boolean isOwner) {}

    private static PlayerTarget resolveAffinityTarget(CommandSourceStack source, NumenPlayer her, String targetName) {
        if (targetName == null || targetName.isBlank()) {
            ServerPlayer caller = source.getPlayer();
            if (caller != null) {
                return new PlayerTarget(caller.getUUID(), caller.getGameProfile().getName(),
                        her.isOwnedByPlayer(caller.getUUID()));
            }
            UUID ownerId = her.getOwnerUuid();
            if (ownerId != null) {
                return new PlayerTarget(ownerId, !her.ownerName().isBlank() ? her.ownerName() : "主人", true);
            }
            return null;
        }
        for (ServerPlayer p : source.getServer().getPlayerList().getPlayers()) {
            if (p instanceof NumenPlayer) continue;
            if (p.getGameProfile().getName().equalsIgnoreCase(targetName)) {
                return new PlayerTarget(p.getUUID(), p.getGameProfile().getName(), her.isOwnedByPlayer(p.getUUID()));
            }
        }
        var store = com.dwinovo.numen.api.affinity.AffinitySavedData.get(source.getServer());
        for (var entry : store.playersOf(her.getUUID()).entrySet()) {
            if (entry.getValue().playerName().equalsIgnoreCase(targetName)) {
                return new PlayerTarget(entry.getKey(), entry.getValue().playerName(),
                        her.isOwnedByPlayer(entry.getKey()));
            }
        }
        source.sendFailure(Component.literal("找不到玩家：" + targetName));
        return null;
    }

    private static int showAffinity(CommandContext<CommandSourceStack> ctx, String targetName) {
        NumenPlayer her = resolveOnlineCompanion(ctx);
        if (her == null) return 0;
        CommandSourceStack source = ctx.getSource();
        boolean canViewOthers = com.dwinovo.numen.api.platform.Services.permissions().isGameMaster(source)
                || (source.getPlayer() != null && her.isOwnedByPlayer(source.getPlayer().getUUID()));
        if (targetName != null && !targetName.isBlank() && !canViewOthers) {
            source.sendFailure(Component.literal("只有同伴的主人或管理员可以查看其他玩家的好感度。"));
            return 0;
        }
        PlayerTarget target = resolveAffinityTarget(source, her, targetName);
        if (target == null) return 0;

        var data = com.dwinovo.numen.api.affinity.AffinitySavedData.of(her, target.uuid(), target.name());
        var tier = data.tier();
        String who = her.getName().getString();
        String roleTag = target.isOwner() ? "（主人）" : "（联机玩家）";
        int filled = Math.max(0, Math.min(10, (data.score() + 100) * 10 / 200));
        String bar = "█".repeat(filled) + "░".repeat(10 - filled);
        var msg = Component.literal("=== " + who + " 对 " + target.name() + roleTag + " 的好感度 ===\n")
                .withStyle(net.minecraft.ChatFormatting.GOLD)
                .append(Component.literal("好感度：").withStyle(net.minecraft.ChatFormatting.GRAY))
                .append(Component.literal("[" + bar + "] " + data.score() + "/100 (" + tier.zhLabel() + ")")
                        .withStyle(tier.color()))
                .append(Component.literal("  心情：" + data.mood()).withStyle(net.minecraft.ChatFormatting.AQUA));
        if (!data.wishes().isEmpty()) {
            StringBuilder wb = new StringBuilder("\n当前心愿：");
            for (int i = 0; i < data.wishes().size(); i++) {
                var w = data.wishes().get(i);
                if (i > 0) wb.append("；");
                wb.append("[").append(w.id()).append("] ").append(w.title());
            }
            msg = msg.append(Component.literal(wb.toString()).withStyle(net.minecraft.ChatFormatting.YELLOW));
        }
        if (!data.likes().isEmpty() || !data.dislikes().isEmpty()) {
            String likes = data.likes().isEmpty() ? "未定" : String.join("、", data.likes());
            String dislikes = data.dislikes().isEmpty() ? "未定" : String.join("、", data.dislikes());
            msg = msg.append(Component.literal("\n喜好：" + likes + "  雷点：" + dislikes)
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
        if (!data.ledger().isEmpty()) {
            StringBuilder lb = new StringBuilder("\n最近小账本：");
            int from = Math.max(0, data.ledger().size() - 4);
            for (int i = from; i < data.ledger().size(); i++) {
                var e = data.ledger().get(i);
                lb.append("\n  ").append(e.delta() > 0 ? "+" : "").append(e.delta()).append(" ").append(e.reason());
            }
            msg = msg.append(Component.literal(lb.toString()).withStyle(net.minecraft.ChatFormatting.WHITE));
        }
        if (canViewOthers && (targetName == null || targetName.isBlank())) {
            var known = com.dwinovo.numen.api.affinity.AffinitySavedData.knownOf(her);
            StringBuilder others = new StringBuilder();
            for (var entry : known.entrySet()) {
                if (entry.getKey().equals(target.uuid())) continue;
                var oa = entry.getValue();
                if (!others.isEmpty()) others.append(" | ");
                String pname = !oa.playerName().isEmpty() ? oa.playerName() : entry.getKey().toString().substring(0, 8);
                others.append(pname).append(':').append(oa.score()).append('(').append(oa.tier().zhLabel()).append(')');
            }
            if (!others.isEmpty()) {
                msg = msg.append(Component.literal("\n其他玩家好感：" + others).withStyle(net.minecraft.ChatFormatting.DARK_AQUA));
            }
        }
        Component out = msg;
        source.sendSuccess(() -> out, false);
        return 1;
    }

    private static int setAffinity(CommandContext<CommandSourceStack> ctx, String targetName) {
        NumenPlayer her = resolveOnlineCompanion(ctx);
        if (her == null) return 0;
        PlayerTarget target = resolveAffinityTarget(ctx.getSource(), her, targetName);
        if (target == null) return 0;
        int score = IntegerArgumentType.getInteger(ctx, "score");
        var store = com.dwinovo.numen.api.affinity.AffinitySavedData.get(her.getServer());
        var data = store.forCompanionPlayer(her.getUUID(), target.uuid(), target.isOwner(), target.name());
        var adj = data.setScore(score, "指令调整", her.getServer().overworld().getDayTime());
        store.markChanged();
        ServerPlayer onlineTarget = her.getServer().getPlayerList().getPlayer(target.uuid());
        if (onlineTarget != null) {
            com.dwinovo.numen.api.affinity.AffinityBoardSync.pushChange(onlineTarget, her.getUUID(), adj.delta(), "指令调整");
        }
        ctx.getSource().sendSuccess(() -> Component.literal("已将 " + her.getName().getString()
                + " 对 " + target.name() + " 的好感度设为 " + adj.afterScore()
                + "（" + adj.afterTier().zhLabel() + "）"), false);
        return 1;
    }

    // ==================== 游戏内零重启热调优命令 (/numen tune) ====================

    private static LiteralArgumentBuilder<CommandSourceStack> tuneCommand() {
        return Commands.literal("tune")
                .executes(NumenCommands::showTune)
                .then(Commands.literal("list").executes(NumenCommands::showTune))
                .then(Commands.literal("add")
                        .then(Commands.argument("rule", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String raw = StringArgumentType.getString(ctx, "rule");
                                    var store = com.dwinovo.numen.api.selftune.SelfTuneSavedData.get(ctx.getSource().getServer());
                                    String added = store.addRule(null, true, raw);
                                    if (added.isEmpty()) {
                                        ctx.getSource().sendFailure(Component.literal("规则内容不能为空。"));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[热调优] 已新增全员实时规则（下一轮立即生效，无需重启）：" + added)
                                            .withStyle(net.minecraft.ChatFormatting.GREEN), false);
                                    return 1;
                                })))
                .then(Commands.literal("remove")
                        .then(Commands.argument("selector", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String sel = StringArgumentType.getString(ctx, "selector");
                                    var store = com.dwinovo.numen.api.selftune.SelfTuneSavedData.get(ctx.getSource().getServer());
                                    String removed = store.removeRule(null, true, sel);
                                    if (removed == null) {
                                        ctx.getSource().sendFailure(Component.literal("未找到匹配的全员热规则：" + sel));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal("[热调优] 已移除全员规则：" + removed)
                                            .withStyle(net.minecraft.ChatFormatting.YELLOW), false);
                                    return 1;
                                })))
                .then(Commands.literal("interval")
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(0,
                                com.dwinovo.numen.api.selftune.SelfTuneSavedData.MAX_IDLE_SECONDS))
                                .executes(ctx -> {
                                    int sec = IntegerArgumentType.getInteger(ctx, "seconds");
                                    var store = com.dwinovo.numen.api.selftune.SelfTuneSavedData.get(ctx.getSource().getServer());
                                    int saved = store.setIdleIntervalSeconds(sec);
                                    int effSec = com.dwinovo.numen.api.selftune.SelfTuneSavedData.effectiveIdleTicks(
                                            ctx.getSource().getServer(),
                                            com.dwinovo.numen.api.config.ReflexConfig.current().idleAutonomyTicks()) / 20;
                                    ctx.getSource().sendSuccess(() -> Component.literal(saved == 0
                                            ? "[热调优] 已恢复默认自主思考心跳间隔（" + effSec + " 秒），立即生效。"
                                            : "[热调优] 已将全员自主思考心跳间隔热调为 " + effSec + " 秒，立即生效。")
                                            .withStyle(net.minecraft.ChatFormatting.AQUA), false);
                                    return 1;
                                })));
    }

    private static int showTune(CommandContext<CommandSourceStack> ctx) {
        var server = ctx.getSource().getServer();
        var store = com.dwinovo.numen.api.selftune.SelfTuneSavedData.get(server);
        int effSec = com.dwinovo.numen.api.selftune.SelfTuneSavedData.effectiveIdleTicks(
                server, com.dwinovo.numen.api.config.ReflexConfig.current().idleAutonomyTicks()) / 20;
        StringBuilder sb = new StringBuilder("[热调优状态] 自主心跳间隔：").append(effSec).append(" 秒");
        if (store.globalRules().isEmpty()) {
            sb.append("\n全员热规则：（暂无，可用 /numen tune add <规则> 实时添加，或直接游戏里让 AI 自己调用 numen.self.add_rule）");
        } else {
            sb.append("\n全员热规则：");
            for (int i = 0; i < store.globalRules().size(); i++) {
                sb.append("\n  ").append(i + 1).append(". ").append(store.globalRules().get(i));
            }
        }
        String text = sb.toString();
        ctx.getSource().sendSuccess(() -> Component.literal(text).withStyle(net.minecraft.ChatFormatting.AQUA), false);
        return 1;
    }
}
