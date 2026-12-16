package com.dwinovo.numen.api;

import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.platform.Services;
import com.dwinovo.numen.api.plugin.PluginRoster;
import com.dwinovo.numen.api.sdk.Doc;
import com.dwinovo.numen.api.sdk.Example;
import com.dwinovo.numen.api.sdk.Fn;
import com.dwinovo.numen.api.sdk.Note;
import com.dwinovo.numen.api.sdk.SeeAlso;
import com.dwinovo.numen.api.sdk.ServerCall;
import com.dwinovo.numen.script.ApiError;
import com.dwinovo.numen.script.ErrorKind;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Class Enhancement 职业选择联动兼容层（零硬依赖，仅在装有 {@code class_enhancement} 时启用）。
 *
 * <h2>为什么 AI 同伴原本无法选择职业</h2>
 * {@code class_enhancement} 仅通过客户端弹窗界面向服务端发送 {@code ClassSelectionPacket}，
 * 服务端假玩家 {@link NumenPlayer} 没有客户端屏幕，永远无法点击选职界面；且整合包也没有直接指定职业的命令。
 *
 * <p>本兼容层通过 Numen 插件机制注册：
 * <ul>
 *   <li>玩家指令 {@code /numen class list | <同伴> | <同伴> <职业ID或中文名> | <同伴> clear}（同伴的主人无需 OP 即可操作名下同伴）；</li>
 *   <li>Lua API {@code class_enhancement.role.list / current / choose}，允许同伴查看并自行选择职业；</li>
 *   <li>身体状态片段 {@code <class .../>}，让同伴实时感知自身是否已选职业及可选列表。</li>
 * </ul>
 * 选职逻辑完全对齐原版 {@code ClassSelectionPacket}：持久化写入 {@code ClassSavedData}、
 * 仅首次选职发放初始装备（防重选/清除后重复刷装备）、应用职业属性修饰符并执行职业命令（如 {@code fightmore updateskill}）。
 */
public final class ForgeClassCompat {

    static final String MOD_ID = "class_enhancement";
    static final String NAMESPACE = "class_enhancement";
    static final String STARTER_GEAR_TAG = "numen_class_starter_granted";
    private static final Pattern COLOR_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");

    private static volatile ClassBridge bridge;
    private static volatile boolean bridgeAttempted;
    private static volatile boolean bridgeErrorLogged;

    private ForgeClassCompat() {}

    static void register() {
        if (!ModList.get().isLoaded(MOD_ID)) {
            return;
        }
        if (!NumenPlugins.admit(PluginRoster.Source.BUNDLED, NAMESPACE, MOD_ID)) {
            return;
        }
        NumenPlugins.register(NAMESPACE, PluginRoster.Unloading.LIVE, ForgeClassCompat::setup);
        Constants.LOG.info("[numen] Class Enhancement companion class integration enabled.");
    }

    static void setup(NumenApi numen) {
        numen.api("role",
                "Class Enhancement: inspect available classes, read your current class, or choose a class for yourself.",
                ClassApi.class);
        numen.contributeBodyState(ForgeClassCompat::bodyState);
        numen.command(buildCommand());
    }

    // ==================== Lua API ====================

    /** 可选职业元数据。 */
    @Doc("One available class defined by Class Enhancement.")
    public record ClassInfo(
            @Doc("Class id passed to choose(), e.g. healer or fighter.") String id,
            @Doc("Display name with Minecraft formatting codes stripped.") String name,
            @Doc("Class description.") String description,
            @Doc("Class stat summary.") String stats) {}

    /** 同伴当前职业状态。 */
    @Doc("This companion's current class status.")
    public record CurrentClass(
            @Doc("Whether this companion currently has a class selected.") boolean selected,
            @Doc("Current class id when selected.") Optional<String> id,
            @Doc("Current class display name when selected.") Optional<String> name,
            @Doc("Current class description when selected.") Optional<String> description,
            @Doc("Current class stats summary when selected.") Optional<String> stats) {}

    /** 选职参数。 */
    public record ChooseArgs(
            @Doc("Class id or display name, e.g. healer, adaptor, master, eater, fighter, or 疗愈师.") String role) {}

    /** 选职结果。 */
    @Doc("Result of selecting a class for this companion.")
    public record ChooseResult(
            @Doc("Chosen class id.") String id,
            @Doc("Chosen class display name.") String name,
            @Doc("Whether starter class gear was granted (true only on the first selection).") boolean grantedGear,
            @Doc("Short summary of what changed.") String summary) {}

    public static final class ClassApi {
        private ClassApi() {}

        @Fn("List all enabled classes available to pick on this server.")
        @Example("class_enhancement.role.list()")
        @Note("Returns the server's configured Class Enhancement roles in display order.")
        @SeeAlso({"class_enhancement.role.current", "class_enhancement.role.choose"})
        public static List<ClassInfo> list(ServerCall call) {
            ClassBridge cb = requireBridge();
            return cb.listClasses().stream().map(ClassEntry::info).toList();
        }

        @Fn("Read your current class selection, if any.")
        @Example("class_enhancement.role.current()")
        @SeeAlso({"class_enhancement.role.list", "class_enhancement.role.choose"})
        public static CurrentClass current(ServerCall call) {
            ClassBridge cb = requireBridge();
            return readCurrentClass(cb, call.her());
        }

        @Fn("Choose a class for yourself by id or display name, receiving starter gear on first selection.")
        @Example("class_enhancement.role.choose(\"healer\")")
        @Note("Starter gear is granted only once; if you already have a class and the server forbids reselection, ask your owner to switch it with /numen class.")
        @SeeAlso({"class_enhancement.role.list", "class_enhancement.role.current"})
        public static ChooseResult choose(ServerCall call, ChooseArgs args) {
            ClassBridge cb = requireBridge();
            SelectionOutcome outcome = applySelection(cb, call.her(), args.role(), false);
            if (!outcome.ok()) {
                throw new ApiError(outcome.errorKind(), outcome.message(), null);
            }
            return new ChooseResult(outcome.chosen().id(), outcome.chosen().name(),
                    outcome.grantedGear(), outcome.message());
        }
    }

    // ==================== /numen class 命令 ====================

    private static LiteralArgumentBuilder<CommandSourceStack> buildCommand() {
        return Commands.literal("class")
                .then(Commands.literal("list").executes(ForgeClassCompat::cmdList))
                .then(Commands.argument("companion", StringArgumentType.string())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                manageableCompanions(ctx.getSource())
                                        .map(body -> StringArgumentType.escapeIfRequired(body.getName().getString())),
                                builder))
                        .executes(ForgeClassCompat::cmdShow)
                        .then(Commands.literal("clear").executes(ForgeClassCompat::cmdClear))
                        .then(Commands.argument("role", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(roleSuggestions(), builder))
                                .executes(ForgeClassCompat::cmdSelect)));
    }

    private static int cmdList(CommandContext<CommandSourceStack> ctx) {
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            ctx.getSource().sendFailure(Component.literal("未能连接 Class Enhancement 职业系统。"));
            return 0;
        }
        List<ClassEntry> classes = cb.listClasses();
        if (classes.isEmpty()) {
            ctx.getSource().sendFailure(Component.literal("当前服务器没有已启用的职业。"));
            return 0;
        }
        String joined = classes.stream()
                .map(c -> c.info().id() + "（" + c.info().name() + "）")
                .collect(Collectors.joining("、"));
        ctx.getSource().sendSuccess(() -> Component.literal("可选职业：" + joined
                + "。用法：/numen class <同伴名> <职业ID或中文名>"), false);
        return classes.size();
    }

    private static int cmdShow(CommandContext<CommandSourceStack> ctx) {
        NumenPlayer companion = resolveTargetCompanion(ctx);
        if (companion == null) {
            return 0;
        }
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            ctx.getSource().sendFailure(Component.literal("未能连接 Class Enhancement 职业系统。"));
            return 0;
        }
        CurrentClass cur = readCurrentClass(cb, companion);
        String who = companion.getName().getString();
        if (!cur.selected()) {
            String available = cb.listClasses().stream()
                    .map(c -> c.info().id() + "(" + c.info().name() + ")")
                    .collect(Collectors.joining(", "));
            ctx.getSource().sendSuccess(() -> Component.literal(
                    who + " 当前尚未选择职业。可选：" + available), false);
            return 1;
        }
        String id = cur.id().orElse("");
        String name = cur.name().orElse(id);
        ctx.getSource().sendSuccess(() -> Component.literal(
                who + " 当前职业：" + name + "（" + id + "）"), false);
        return 1;
    }

    private static int cmdSelect(CommandContext<CommandSourceStack> ctx) {
        NumenPlayer companion = resolveTargetCompanion(ctx);
        if (companion == null) {
            return 0;
        }
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            ctx.getSource().sendFailure(Component.literal("未能连接 Class Enhancement 职业系统。"));
            return 0;
        }
        String roleQuery = StringArgumentType.getString(ctx, "role");
        // 主人或 OP 通过 /numen class 显式指定时允许切换职业，但仍遵循防重复刷装备守卫
        SelectionOutcome outcome = applySelection(cb, companion, roleQuery, true);
        if (!outcome.ok()) {
            ctx.getSource().sendFailure(Component.literal(outcome.message()));
            return 0;
        }
        ctx.getSource().sendSuccess(() -> Component.literal(outcome.message()), false);
        return 1;
    }

    private static int cmdClear(CommandContext<CommandSourceStack> ctx) {
        NumenPlayer companion = resolveTargetCompanion(ctx);
        if (companion == null) {
            return 0;
        }
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            ctx.getSource().sendFailure(Component.literal("未能连接 Class Enhancement 职业系统。"));
            return 0;
        }
        String who = companion.getName().getString();
        try {
            String removed = cb.clearClass(companion);
            if (removed == null || removed.isBlank()) {
                ctx.getSource().sendSuccess(() -> Component.literal(who + " 本身没有已选职业。"), false);
            } else {
                ctx.getSource().sendSuccess(() -> Component.literal("已清除 " + who + " 的职业（原为 " + removed + "）并移除职业属性加成。"), false);
            }
            return 1;
        } catch (Throwable t) {
            Constants.LOG.warn("[numen] failed to clear class for companion {}", companion.getUUID(), t);
            ctx.getSource().sendFailure(Component.literal("清除职业失败：" + t.getMessage()));
            return 0;
        }
    }

    private static NumenPlayer resolveTargetCompanion(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "companion");
        List<NumenPlayer> pool = manageableCompanions(source).toList();
        List<NumenPlayer> exact = pool.stream()
                .filter(body -> body.getName().getString().equals(name))
                .toList();
        List<NumenPlayer> matched = !exact.isEmpty() ? exact : pool.stream()
                .filter(body -> body.getName().getString().equalsIgnoreCase(name))
                .toList();
        if (matched.size() == 1) {
            return matched.get(0);
        }
        if (matched.isEmpty()) {
            source.sendFailure(Component.literal("未找到你可管理的在线同伴：" + name));
        } else {
            source.sendFailure(Component.literal("存在多个名为 " + name + " 的同伴，请先区分名字。"));
        }
        return null;
    }

    private static Stream<NumenPlayer> manageableCompanions(CommandSourceStack source) {
        if (source == null || source.getServer() == null) {
            return Stream.empty();
        }
        boolean gm = Services.permissions().isGameMaster(source);
        ServerPlayer caller = source.getPlayer();
        return source.getServer().getPlayerList().getPlayers().stream()
                .filter(p -> p instanceof NumenPlayer)
                .map(p -> (NumenPlayer) p)
                .filter(body -> gm || (caller != null && body.isOwnedByPlayer(caller.getUUID())));
    }

    private static List<String> roleSuggestions() {
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            return List.of();
        }
        return cb.listClasses().stream().map(c -> c.info().id()).toList();
    }

    // ==================== 身体状态与纯逻辑辅助 ====================

    private static String bodyState(NumenPlayer companion) {
        ClassBridge cb = resolveBridge();
        if (cb == null || companion == null) {
            return "";
        }
        try {
            List<ClassInfo> available = cb.listClasses().stream().map(ClassEntry::info).toList();
            String currentId = cb.getClassId(companion);
            return formatBodyState(currentId, available);
        } catch (Throwable t) {
            if (!bridgeErrorLogged) {
                bridgeErrorLogged = true;
                Constants.LOG.warn("[numen] failed to read class body state (logged once)", t);
            }
            return "";
        }
    }

    /** 将职业状态格式化为紧凑 XML 片段；无可用职业时返回空串。 */
    static String formatBodyState(String currentId, List<ClassInfo> available) {
        if (currentId != null && !currentId.isBlank()) {
            String displayName = available.stream()
                    .filter(c -> c.id().equals(currentId))
                    .map(ClassInfo::name)
                    .findFirst()
                    .orElse(currentId);
            return "<class id=\"" + xmlAttr(currentId) + "\" name=\"" + xmlAttr(displayName) + "\"/>";
        }
        if (available == null || available.isEmpty()) {
            return "";
        }
        String list = available.stream()
                .map(c -> c.id() + "(" + c.name() + ")")
                .collect(Collectors.joining(", "));
        return "<class status=\"unselected\" available=\"" + xmlAttr(list) + "\"/>";
    }

    /** 清理 Minecraft 颜色与格式码（如 {@code §l疗愈师} -> {@code 疗愈师}）。 */
    static String stripFormatting(String raw) {
        if (raw == null) {
            return "";
        }
        return COLOR_CODES.matcher(raw).replaceAll("").trim();
    }

    /** 先按 id（忽略大小写）匹配，再按去色后的展示名（忽略大小写）匹配。 */
    static Optional<ClassInfo> matchClass(List<ClassInfo> available, String query) {
        if (available == null || query == null) {
            return Optional.empty();
        }
        String needle = stripFormatting(query);
        if (needle.length() >= 2 && ((needle.startsWith("\"") && needle.endsWith("\""))
                || (needle.startsWith("'") && needle.endsWith("'")))) {
            needle = needle.substring(1, needle.length() - 1).trim();
        }
        if (needle.isEmpty()) {
            return Optional.empty();
        }
        String lower = needle.toLowerCase(Locale.ROOT);
        for (ClassInfo info : available) {
            if (info.id().toLowerCase(Locale.ROOT).equals(lower)) {
                return Optional.of(info);
            }
        }
        for (ClassInfo info : available) {
            if (info.name().toLowerCase(Locale.ROOT).equals(lower)) {
                return Optional.of(info);
            }
        }
        return Optional.empty();
    }

    /** 仅当之前未选过职业且持久数据未标记领过初始职业装备时，允许发放初始装备（防止重复刷装备）。 */
    static boolean shouldGrantStarterGear(String previousClassId, CompoundTag persistentData) {
        if (previousClassId != null && !previousClassId.isBlank()) {
            return false;
        }
        CompoundTag persisted = persistentData.getCompound(Player.PERSISTED_NBT_TAG);
        return !persisted.getBoolean(STARTER_GEAR_TAG);
    }

    static void markStarterGearGranted(CompoundTag persistentData) {
        CompoundTag persisted = persistentData.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.putBoolean(STARTER_GEAR_TAG, true);
        persistentData.put(Player.PERSISTED_NBT_TAG, persisted);
    }

    private static String xmlAttr(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    // ==================== 核心选职执行 ====================

    record ClassEntry(ClassInfo info, Object rawPlayerClass) {}

    record SelectionOutcome(boolean ok, ErrorKind errorKind, ClassInfo chosen, boolean grantedGear, String message) {}

    private static CurrentClass readCurrentClass(ClassBridge cb, NumenPlayer companion) {
        String currentId = cb.getClassId(companion);
        if (currentId == null || currentId.isBlank()) {
            return new CurrentClass(false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }
        Optional<ClassInfo> info = cb.listClasses().stream()
                .map(ClassEntry::info)
                .filter(c -> c.id().equals(currentId))
                .findFirst();
        if (info.isEmpty()) {
            return new CurrentClass(true, Optional.of(currentId), Optional.of(currentId),
                    Optional.empty(), Optional.empty());
        }
        ClassInfo found = info.get();
        return new CurrentClass(true, Optional.of(found.id()), Optional.of(found.name()),
                Optional.of(found.description()), Optional.of(found.stats()));
    }

    private static SelectionOutcome applySelection(ClassBridge cb, NumenPlayer companion,
                                                   String query, boolean allowOverrideLocked) {
        List<ClassEntry> entries = cb.listClasses();
        if (entries.isEmpty()) {
            return new SelectionOutcome(false, ErrorKind.FAILED, null, false,
                    "当前服务器没有已启用的职业。");
        }
        List<ClassInfo> infos = entries.stream().map(ClassEntry::info).toList();
        Optional<ClassInfo> matched = matchClass(infos, query);
        if (matched.isEmpty()) {
            String available = infos.stream()
                    .map(c -> c.id() + "(" + c.name() + ")")
                    .collect(Collectors.joining(", "));
            return new SelectionOutcome(false, ErrorKind.NOT_FOUND, null, false,
                    "未知职业 '" + query + "'。可选：" + available);
        }
        ClassInfo targetInfo = matched.get();
        ClassEntry entry = entries.stream()
                .filter(e -> e.info().id().equals(targetInfo.id()))
                .findFirst()
                .orElseThrow();

        String previous;
        try {
            previous = cb.getClassId(companion);
        } catch (Throwable t) {
            return new SelectionOutcome(false, ErrorKind.FAILED, null, false,
                    "读取当前职业失败：" + t.getMessage());
        }

        if (previous != null && !previous.isBlank() && !allowOverrideLocked
                && !cb.isReselectionAllowed() && !companion.hasPermissions(2)) {
            if (previous.equals(targetInfo.id())) {
                return new SelectionOutcome(true, null, targetInfo, false,
                        companion.getName().getString() + " 已经是 " + targetInfo.name() + "（" + targetInfo.id() + "）。");
            }
            return new SelectionOutcome(false, ErrorKind.DENIED, null, false,
                    "当前已选择职业 '" + previous + "'，服务器不允许自行重选；可请主人使用 /numen class "
                            + companion.getName().getString() + " " + targetInfo.id() + " 切换。");
        }

        boolean grantGear = shouldGrantStarterGear(previous, companion.getPersistentData());
        try {
            cb.saveClass(companion, targetInfo.id());
            ForgeFakePlayerCompat.finishSetup(companion.getPersistentData());
            if (grantGear) {
                cb.grantStarterItems(companion, entry.rawPlayerClass());
                markStarterGearGranted(companion.getPersistentData());
            }
            cb.applyClassAttributes(companion);
            cb.executeClassCommands(companion, entry.rawPlayerClass());
            companion.level().playSound(null, companion.blockPosition(),
                    SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 1.0f);
            String who = companion.getName().getString();
            String msg = "已为 " + who + " 选择职业：" + targetInfo.name() + "（" + targetInfo.id() + "）"
                    + (grantGear ? "，已发放职业初始装备并应用属性与职业技能。" : "，已切换职业属性与技能（未重复发放初始装备）。");
            return new SelectionOutcome(true, null, targetInfo, grantGear, msg);
        } catch (Throwable t) {
            Constants.LOG.warn("[numen] failed to apply class '{}' to companion {}", targetInfo.id(), companion.getUUID(), t);
            return new SelectionOutcome(false, ErrorKind.FAILED, null, false,
                    "应用职业 '" + targetInfo.id() + "' 失败：" + t.getMessage());
        }
    }

    private static ClassBridge requireBridge() {
        ClassBridge cb = resolveBridge();
        if (cb == null) {
            throw new ApiError(ErrorKind.FAILED, "Class Enhancement mod bridge is unavailable on this server.", null);
        }
        return cb;
    }

    private static ClassBridge resolveBridge() {
        if (bridgeAttempted) {
            return bridge;
        }
        synchronized (ForgeClassCompat.class) {
            if (bridgeAttempted) {
                return bridge;
            }
            bridgeAttempted = true;
            try {
                bridge = ClassBridge.bind();
            } catch (Throwable t) {
                Constants.LOG.warn("[numen] Class Enhancement detected, but class bridge could not bind: {}",
                        t.toString());
            }
            return bridge;
        }
    }

    // ==================== Class Enhancement 反射桥 ====================

    /**
     * 反射桥接 {@code class_enhancement-0.1.jar}：
     * 仅反射第三方模组自身明文成员；原版 {@link SavedData#setDirty()} 与 {@link ServerPlayer} 背包方法均走静态类型调用以兼容 SRG。
     */
    static final class ClassBridge {
        private final Field classesListField;
        private final Field classMapField;
        private final Method applyClassAttributesMethod;
        private final Method executeClassCommandsMethod;

        private final Method savedDataGetMethod;
        private final Field playerClassesField;

        private final Field pcIdField;
        private final Field pcDisplayNameField;
        private final Field pcDescriptionField;
        private final Field pcStatsInfoField;
        private final Field pcMainHandField;
        private final Field pcOffHandField;
        private final Field pcArmorItemsField;
        private final Field pcInventoryItemsField;

        private final Field configSpecField;
        private final Field allowReselectionField;

        private ClassBridge(Field classesListField,
                            Field classMapField,
                            Method applyClassAttributesMethod,
                            Method executeClassCommandsMethod,
                            Method savedDataGetMethod,
                            Field playerClassesField,
                            Field pcIdField,
                            Field pcDisplayNameField,
                            Field pcDescriptionField,
                            Field pcStatsInfoField,
                            Field pcMainHandField,
                            Field pcOffHandField,
                            Field pcArmorItemsField,
                            Field pcInventoryItemsField,
                            Field configSpecField,
                            Field allowReselectionField) {
            this.classesListField = classesListField;
            this.classMapField = classMapField;
            this.applyClassAttributesMethod = applyClassAttributesMethod;
            this.executeClassCommandsMethod = executeClassCommandsMethod;
            this.savedDataGetMethod = savedDataGetMethod;
            this.playerClassesField = playerClassesField;
            this.pcIdField = pcIdField;
            this.pcDisplayNameField = pcDisplayNameField;
            this.pcDescriptionField = pcDescriptionField;
            this.pcStatsInfoField = pcStatsInfoField;
            this.pcMainHandField = pcMainHandField;
            this.pcOffHandField = pcOffHandField;
            this.pcArmorItemsField = pcArmorItemsField;
            this.pcInventoryItemsField = pcInventoryItemsField;
            this.configSpecField = configSpecField;
            this.allowReselectionField = allowReselectionField;
        }

        static ClassBridge bind() throws ReflectiveOperationException {
            ClassLoader cl = ForgeClassCompat.class.getClassLoader();
            Class<?> mainClass = Class.forName("com.misanthropy.linggango.class_enhancement.ClassEnhancement", false, cl);
            Class<?> savedDataClass = Class.forName(
                    "com.misanthropy.linggango.class_enhancement.ClassEnhancement$ClassSavedData", false, cl);
            Class<?> playerClassType = Class.forName(
                    "com.misanthropy.linggango.class_enhancement.ClassEnhancement$PlayerClass", false, cl);
            Class<?> configClass = Class.forName(
                    "com.misanthropy.linggango.class_enhancement.config.CommonConfig", false, cl);

            Field classesList = mainClass.getField("CLASSES");
            Field classMap = mainClass.getField("CLASS_MAP");
            Method applyAttrs = mainClass.getDeclaredMethod("applyClassAttributes", Player.class);
            applyAttrs.setAccessible(true);
            Method execCmds = mainClass.getDeclaredMethod("executeClassCommands", ServerPlayer.class, playerClassType);
            execCmds.setAccessible(true);

            Method getSavedData = savedDataClass.getMethod("get", ServerLevel.class);
            Field playerClasses = savedDataClass.getField("playerClasses");

            Field pcId = playerClassType.getField("id");
            Field pcName = playerClassType.getField("displayName");
            Field pcDesc = playerClassType.getField("description");
            Field pcStats = playerClassType.getField("statsInfo");
            Field pcMainHand = playerClassType.getField("mainHandItem");
            Field pcOffHand = playerClassType.getField("offHandItem");
            Field pcArmor = playerClassType.getField("armorItems");
            Field pcInv = playerClassType.getField("inventoryItems");

            Field spec = configClass.getField("SPEC");
            Field allowReselect = configClass.getField("ALLOW_CLASS_RESELECTION");

            return new ClassBridge(classesList, classMap, applyAttrs, execCmds,
                    getSavedData, playerClasses,
                    pcId, pcName, pcDesc, pcStats, pcMainHand, pcOffHand, pcArmor, pcInv,
                    spec, allowReselect);
        }

        List<ClassEntry> listClasses() {
            try {
                Map<String, ClassEntry> ordered = new LinkedHashMap<>();
                Object rawList = classesListField.get(null);
                if (rawList instanceof Collection<?> list) {
                    for (Object pc : list) {
                        ClassEntry entry = toEntry(pc);
                        if (entry != null) {
                            ordered.putIfAbsent(entry.info().id(), entry);
                        }
                    }
                }
                Object rawMap = classMapField.get(null);
                if (rawMap instanceof Map<?, ?> map) {
                    for (Object pc : map.values()) {
                        ClassEntry entry = toEntry(pc);
                        if (entry != null) {
                            ordered.putIfAbsent(entry.info().id(), entry);
                        }
                    }
                }
                return new ArrayList<>(ordered.values());
            } catch (ReflectiveOperationException e) {
                Constants.LOG.warn("[numen] failed to read Class Enhancement class list", e);
                return List.of();
            }
        }

        private ClassEntry toEntry(Object pc) throws IllegalAccessException {
            if (pc == null) {
                return null;
            }
            String id = (String) pcIdField.get(pc);
            if (id == null || id.isBlank()) {
                return null;
            }
            String name = stripFormatting((String) pcDisplayNameField.get(pc));
            if (name.isEmpty()) {
                name = id;
            }
            String desc = stripFormatting((String) pcDescriptionField.get(pc));
            String stats = stripFormatting((String) pcStatsInfoField.get(pc));
            return new ClassEntry(new ClassInfo(id, name, desc, stats), pc);
        }

        @SuppressWarnings("unchecked")
        private Map<UUID, String> playerClassesMap(SavedData savedData) throws IllegalAccessException {
            return (Map<UUID, String>) playerClassesField.get(savedData);
        }

        private SavedData savedData(ServerPlayer player) throws ReflectiveOperationException {
            Object raw = savedDataGetMethod.invoke(null, player.serverLevel());
            return (SavedData) raw;
        }

        String getClassId(ServerPlayer player) {
            try {
                SavedData data = savedData(player);
                return playerClassesMap(data).get(player.getUUID());
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        void saveClass(ServerPlayer player, String classId) throws ReflectiveOperationException {
            SavedData data = savedData(player);
            playerClassesMap(data).put(player.getUUID(), classId);
            data.setDirty();
        }

        String clearClass(ServerPlayer player) throws ReflectiveOperationException {
            SavedData data = savedData(player);
            String removed = playerClassesMap(data).remove(player.getUUID());
            if (removed != null) {
                data.setDirty();
            }
            applyClassAttributes(player);
            return removed;
        }

        boolean isReselectionAllowed() {
            try {
                ForgeConfigSpec spec = (ForgeConfigSpec) configSpecField.get(null);
                if (spec == null || !spec.isLoaded()) {
                    return false;
                }
                ForgeConfigSpec.BooleanValue val = (ForgeConfigSpec.BooleanValue) allowReselectionField.get(null);
                return val != null && Boolean.TRUE.equals(val.get());
            } catch (Throwable ignored) {
                return false;
            }
        }

        void applyClassAttributes(Player player) throws ReflectiveOperationException {
            applyClassAttributesMethod.invoke(null, player);
        }

        void executeClassCommands(ServerPlayer player, Object rawPlayerClass) throws ReflectiveOperationException {
            executeClassCommandsMethod.invoke(null, player, rawPlayerClass);
        }

        void grantStarterItems(ServerPlayer player, Object rawPlayerClass) throws IllegalAccessException {
            ItemStack mainHand = (ItemStack) pcMainHandField.get(rawPlayerClass);
            if (mainHand != null && !mainHand.isEmpty()) {
                equipSlotSafely(player, EquipmentSlot.MAINHAND, mainHand.copy());
            }
            ItemStack offHand = (ItemStack) pcOffHandField.get(rawPlayerClass);
            if (offHand != null && !offHand.isEmpty()) {
                equipSlotSafely(player, EquipmentSlot.OFFHAND, offHand.copy());
            }
            Object armorRaw = pcArmorItemsField.get(rawPlayerClass);
            if (armorRaw instanceof List<?> armorList) {
                for (Object elem : armorList) {
                    if (!(elem instanceof ItemStack stack) || stack.isEmpty()) {
                        continue;
                    }
                    EquipmentSlot slot = LivingEntity.getEquipmentSlotForItem(stack);
                    if (slot.getType() == EquipmentSlot.Type.ARMOR) {
                        equipSlotSafely(player, slot, stack.copy());
                    } else {
                        giveOrDrop(player, stack.copy());
                    }
                }
            }
            Object invRaw = pcInventoryItemsField.get(rawPlayerClass);
            if (invRaw instanceof List<?> invList) {
                for (Object elem : invList) {
                    if (elem instanceof ItemStack stack && !stack.isEmpty()) {
                        giveOrDrop(player, stack.copy());
                    }
                }
            }
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
        }

        private static void equipSlotSafely(ServerPlayer player, EquipmentSlot slot, ItemStack incoming) {
            ItemStack previous = player.getItemBySlot(slot);
            ItemStack displaced = previous.isEmpty() ? ItemStack.EMPTY : previous.copy();
            player.setItemSlot(slot, incoming);
            if (!displaced.isEmpty()) {
                giveOrDrop(player, displaced);
            }
        }

        private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
            if (!player.getInventory().add(stack)) {
                player.drop(stack, false);
            }
        }
    }
}
