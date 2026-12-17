package com.dwinovo.numen.api.selftune;

import com.dwinovo.numen.api.config.ReflexConfig;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.sdk.Doc;
import com.dwinovo.numen.api.sdk.Example;
import com.dwinovo.numen.api.sdk.Fn;
import com.dwinovo.numen.api.sdk.Note;
import com.dwinovo.numen.api.sdk.SeeAlso;
import com.dwinovo.numen.api.sdk.ServerCall;
import com.dwinovo.numen.script.ApiError;
import com.dwinovo.numen.script.ErrorKind;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code numen.self}：游戏内零重启 AI 自我热调优 API（内置大脑与云端外接 MCP 大脑共用）。
 *
 * <p>当 AI 自己意识到太被动/爱问下一步/某条习惯不好，或玩家在游戏里直接提出长期行为改进意见时，
 * 直接调用 {@code numen.self.add_rule} / {@code set_idle_interval} 当场生效并持久化，
 * 无需退出游戏改源码或找外部代理重编译。
 */
public final class SelfTuneApi {

    private SelfTuneApi() {}

    @Doc("Current live self-tuning rules and autonomous heartbeat pace.")
    public record SelfTuneState(
            @Doc("Effective autonomous idle heartbeat interval in seconds.") int idleIntervalSeconds,
            @Doc("Global live rules active for every companion and every persona in this world.") List<String> globalRules,
            @Doc("Personal live rules active for this companion.") List<String> personalRules) {}

    @Doc("Result of adding or removing a live behavioral rule.")
    public record SelfRuleOutcome(
            @Doc("Scope modified: self or global.") String scope,
            @Doc("The rule text added or removed.") String rule,
            @Doc("Updated rule list in that scope.") List<String> rules) {}

    @Doc("Result of changing the autonomous heartbeat interval.")
    public record SelfPaceOutcome(
            @Doc("Effective autonomous idle interval in seconds (takes effect immediately).") int idleIntervalSeconds,
            @Doc("True if using default config rather than a custom override.") boolean usingDefault) {}

    public record SelfAddRuleArgs(
            @Doc("Short, concrete live rule to apply immediately on every future turn (e.g. '做完事直接开启下一步，绝不反问下一步干什么').") String rule,
            @Doc("Optional scope: 'self' (default, this companion only) or 'global' (all companions & all personas in this world).") Optional<String> scope) {}

    public record SelfRemoveRuleArgs(
            @Doc("1-based rule index or keyword substring to remove.") String selector,
            @Doc("Optional scope: 'self' (default) or 'global'.") Optional<String> scope) {}

    public record SelfIntervalArgs(
            @Doc("Idle autonomous heartbeat interval in seconds (2..120; 0 restores default).") int seconds) {}

    @Fn("Inspect your current live self-tuning rules (global & personal) and autonomous heartbeat interval.")
    @Example("numen.self.status()")
    @SeeAlso({"numen.self.add_rule", "numen.self.remove_rule", "numen.self.set_idle_interval"})
    public static SelfTuneState status(ServerCall call) {
        NumenPlayer her = call.her();
        SelfTuneSavedData store = SelfTuneSavedData.get(her.getServer());
        int effTicks = SelfTuneSavedData.effectiveIdleTicks(her.getServer(),
                ReflexConfig.current().idleAutonomyTicks());
        return new SelfTuneState(Math.max(0, effTicks / 20), store.globalRules(), store.companionRules(her.getUUID()));
    }

    @Fn("Live-update your own behavior (or all companions globally) without restarting the game: takes effect on the very next turn and persists in the save.")
    @Example("numen.self.add_rule(\"刚进世界或干完活立刻自己定下一个目标动手，绝不问下一步干什么\")")
    @Example("numen.self.add_rule(\"下雨天先找屋檐或搭棚子\", {scope = \"global\"})")
    @Note("Use this whenever you catch yourself being passive/repetitive or when your owner gives standing behavioral feedback in-game — no need to quit the game to edit files.")
    @SeeAlso({"numen.self.status", "numen.self.remove_rule", "numen.self.set_idle_interval"})
    public static SelfRuleOutcome add_rule(ServerCall call, SelfAddRuleArgs args) {
        NumenPlayer her = call.her();
        boolean global = isGlobal(args.scope());
        SelfTuneSavedData store = SelfTuneSavedData.get(her.getServer());
        String added = store.addRule(her.getUUID(), global, args.rule());
        if (added.isEmpty()) {
            throw new ApiError(ErrorKind.BAD_ARGUMENT, "rule must not be blank", null);
        }
        return new SelfRuleOutcome(global ? "global" : "self", added,
                global ? store.globalRules() : store.companionRules(her.getUUID()));
    }

    @Fn("Remove an outdated or superseded live self-tuning rule by 1-based index or keyword.")
    @Example("numen.self.remove_rule(\"1\")")
    @Example("numen.self.remove_rule(\"下雨天\", {scope = \"global\"})")
    @SeeAlso({"numen.self.status", "numen.self.add_rule"})
    public static SelfRuleOutcome remove_rule(ServerCall call, SelfRemoveRuleArgs args) {
        NumenPlayer her = call.her();
        boolean global = isGlobal(args.scope());
        SelfTuneSavedData store = SelfTuneSavedData.get(her.getServer());
        String removed = store.removeRule(her.getUUID(), global, args.selector());
        if (removed == null) {
            throw new ApiError(ErrorKind.NOT_FOUND, "no matching live rule for '" + args.selector() + "'", null);
        }
        return new SelfRuleOutcome(global ? "global" : "self", removed,
                global ? store.globalRules() : store.companionRules(her.getUUID()));
    }

    @Fn("Live-adjust how quickly idle companions wake up to think and act on their own (2..120 seconds, 0 = default).")
    @Example("numen.self.set_idle_interval(3)")
    @Note("Takes effect immediately in the running world without restarting.")
    @SeeAlso({"numen.self.status", "numen.self.add_rule"})
    public static SelfPaceOutcome set_idle_interval(ServerCall call, SelfIntervalArgs args) {
        NumenPlayer her = call.her();
        SelfTuneSavedData store = SelfTuneSavedData.get(her.getServer());
        int saved = store.setIdleIntervalSeconds(args.seconds());
        int effTicks = SelfTuneSavedData.effectiveIdleTicks(her.getServer(),
                ReflexConfig.current().idleAutonomyTicks());
        return new SelfPaceOutcome(Math.max(0, effTicks / 20), saved == 0);
    }

    private static boolean isGlobal(Optional<String> scope) {
        if (scope == null || scope.isEmpty()) {
            return false;
        }
        String s = scope.get().trim().toLowerCase(Locale.ROOT);
        return s.equals("global") || s.equals("all") || s.equals("全局") || s.equals("全员");
    }
}
