package com.dwinovo.numen.api.affinity;

import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.sdk.Doc;
import com.dwinovo.numen.api.sdk.EntityLabel;
import com.dwinovo.numen.api.sdk.Example;
import com.dwinovo.numen.api.sdk.Fn;
import com.dwinovo.numen.api.sdk.Note;
import com.dwinovo.numen.api.sdk.Omitted;
import com.dwinovo.numen.api.sdk.SeeAlso;
import com.dwinovo.numen.api.sdk.ServerCall;
import com.dwinovo.numen.script.ApiError;
import com.dwinovo.numen.script.ErrorKind;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code numen.affinity}：同伴自主掌控的多人独立好感度、心情、心愿单与恩怨小账本 API（内置大脑与外接 MCP 大脑共用）。
 *
 * <p>核心原则：
 * <ul>
 *   <li><b>按每位玩家完全独立建档</b>：对创建它的主人默认初始满好感 100，对其他联机玩家默认初始一般 15；</li>
 *   <li><b>好感度怎么变、想要什么礼物、定下什么心愿、算不算完成，完全由 AI 同伴自己说了算</b>；</li>
 *   <li>下降痛快（单次最多 -30），恢复克制防刷（低好感伤痕阻力 + 60 秒恢复冷却），通知精准发给当事玩家。</li>
 * </ul>
 */
public final class AffinityApi {

    private AffinityApi() {}

    @Doc("A wish, favor, or mini-challenge set by this companion for a specific player.")
    public record AffinityWish(
            @Doc("Wish id, e.g. w1.") String id,
            @Doc("What the companion wants or challenged that player to do.") String title) {}

    @Doc("One recorded favor or grudge entry in the companion's memory ledger for a player.")
    public record AffinityRecord(
            @Doc("Affinity delta applied for this event.") int delta,
            @Doc("Short reason recorded by the companion.") String reason) {}

    @Doc("Brief standing summary toward another multiplayer player known to this companion.")
    public record AffinityPeer(
            @Doc("Player display name or label.") String player,
            @Doc("Whether this player is your owner/creator.") boolean isOwner,
            @Doc("Affinity score toward this player (-100..100).") int score,
            @Doc("Relationship tier id.") String tier,
            @Doc("Current mood toward this player.") String mood,
            @Doc("Number of open wishes for this player.") int openWishes) {}

    @Doc("Full snapshot of this companion's affinity toward one player, plus summaries of other known players.")
    public record AffinityState(
            @Doc("Player name or label this standing belongs to.") String targetPlayer,
            @Doc("Whether this target player is your owner/creator.") boolean isOwner,
            @Doc("Current affinity score from -100 to 100.") int score,
            @Doc("Relationship tier id: hostile, resentful, distant, companion, close_friend, or soulmate.") String tier,
            @Doc("Relationship tier display label.") String label,
            @Doc("Current mood word toward this player.") String mood,
            @Doc("Behavior guidance cue for this relationship tier.") String attitude,
            @Doc("Things this companion likes.") List<String> likes,
            @Doc("Things this companion dislikes or pet peeves.") List<String> dislikes,
            @Doc("Open wishes or challenges set for this player.") List<AffinityWish> wishes,
            @Doc("Recent favors and grudges with this player in chronological order.") List<AffinityRecord> ledger,
            @Doc("Other multiplayer players you have standings with (excluding targetPlayer).") List<AffinityPeer> others) {}

    public record StatusArgs(
            @Doc("Optional player name, entity id (player@ab12cd), or UUID to inspect.")
            @Omitted("defaults to your owner") Optional<String> player) {}

    public record AdjustArgs(
            @Doc("Affinity change to apply (drops up to -30 freely; gains capped at +8, or +5 when trust < 40, and damped to <= +2 within 60s of the last gain).") int delta,
            @Doc("Short honest reason why your feelings changed.") String reason,
            @Doc("Optional new mood word, e.g. 开心, 得意, 生气, 炸毛, 委屈, 傲娇.")
            @Omitted("keep current mood") Optional<String> mood,
            @Doc("Optional target player name, entity id (player@ab12cd), or UUID in multiplayer.")
            @Omitted("defaults to your owner") Optional<String> player) {}

    @Doc("Outcome of adjusting affinity toward a player.")
    public record AffinityChange(
            @Doc("Player whose affinity was changed.") String targetPlayer,
            @Doc("Score before this change.") int beforeScore,
            @Doc("Score after this change.") int afterScore,
            @Doc("Actual delta applied after asymmetric trust recovery damping and clamping.") int delta,
            @Doc("Relationship tier id after the change.") String tier,
            @Doc("Relationship tier label after the change.") String label,
            @Doc("Whether the relationship tier changed.") boolean tierChanged,
            @Doc("True when a positive gain was damped by trust-recovery resistance or cooldown.") boolean dampened,
            @Doc("Current mood toward this player.") String mood) {}

    public record WishArgs(
            @Doc("Action to perform: add, complete, or cancel.") String action,
            @Doc("Wish/request/challenge title when action is add.")
            @Omitted("required when action is add") Optional<String> title,
            @Doc("Wish id (e.g. w1) or exact title when action is complete or cancel.")
            @Omitted("required when action is complete or cancel") Optional<String> id,
            @Doc("Optional affinity bonus (1..12, or up to +8 when trust < 40) awarded when action is complete.")
            @Omitted("defaults to +8 on complete") Optional<Integer> bonus,
            @Doc("Optional short note recorded in the ledger.")
            @Omitted("uses the wish title") Optional<String> reason,
            @Doc("Optional target player name, entity id (player@ab12cd), or UUID in multiplayer.")
            @Omitted("defaults to your owner") Optional<String> player) {}

    @Doc("Outcome of managing a companion wish for a player.")
    public record AffinityWishOutcome(
            @Doc("Player this wish belongs to.") String targetPlayer,
            @Doc("Action executed: add, complete, or cancel.") String action,
            @Doc("Wish id affected.") String id,
            @Doc("Wish title affected.") String title,
            @Doc("Current affinity score toward this player after this action.") int score,
            @Doc("Current relationship tier id.") String tier,
            @Doc("Remaining open wishes for this player.") List<AffinityWish> openWishes) {}

    public record ProfileArgs(
            @Doc("Optional new mood word.") @Omitted("keep current mood") Optional<String> mood,
            @Doc("Optional list of things you like (replaces previous likes, up to 6).")
            @Omitted("keep current likes") Optional<List<String>> likes,
            @Doc("Optional list of things you dislike (replaces previous dislikes, up to 6).")
            @Omitted("keep current dislikes") Optional<List<String>> dislikes,
            @Doc("Optional target player name, entity id (player@ab12cd), or UUID in multiplayer.")
            @Omitted("defaults to your owner") Optional<String> player) {}

    /** 解析后的目标玩家身份（支持在线玩家和离线已建档玩家）。 */
    record Target(UUID uuid, String displayName, boolean isOwner, ServerPlayer online) {}

    @Fn("Read your full affinity score, relationship tier, mood, preferences, open wishes and ledger for your owner or a specific multiplayer player.")
    @Example("numen.affinity.status()")
    @Example("numen.affinity.status({player = \"Alex\"})")
    @Note("Each player has their own independent affinity record (owner starts at 100; other players start at 15). Omitting player returns your owner's record plus a summary of other known players.")
    @SeeAlso({"numen.affinity.adjust", "numen.affinity.wish", "numen.affinity.profile"})
    public static AffinityState status(ServerCall call, StatusArgs args) {
        NumenPlayer her = call.her();
        Target target = resolveTarget(her, args.player());
        AffinitySavedData store = AffinitySavedData.get(her.getServer());
        CompanionAffinity data = store.forCompanionPlayer(her.getUUID(), target.uuid(), target.isOwner(), target.displayName());
        return toStatus(her, target, data, store);
    }

    @Fn("Change your affinity toward your owner or a specific multiplayer player based on how they treated you.")
    @Example("numen.affinity.adjust(5, \"brought me cooked beef\", {mood = \"开心\"})")
    @Example("numen.affinity.adjust(-18, \"hit me for no reason\", {mood = \"炸毛\", player = \"Alex\"})")
    @Note("Each player is tracked independently (owner starts full at 100; other players start neutral at 15). Drops apply fast (up to -30), while gains recover slowly (up to +8, +5 while below 40, damped within 60s of the last gain).")
    @SeeAlso({"numen.affinity.status", "numen.affinity.wish", "numen.affinity.profile"})
    public static AffinityChange adjust(ServerCall call, AdjustArgs args) {
        NumenPlayer her = call.her();
        Target target = resolveTarget(her, args.player());
        AffinitySavedData store = AffinitySavedData.get(her.getServer());
        CompanionAffinity data = store.forCompanionPlayer(her.getUUID(), target.uuid(), target.isOwner(), target.displayName());
        long dayTime = her.getServer().overworld().getDayTime();
        CompanionAffinity.Adjustment adj = data.adjust(args.delta(), args.reason(), args.mood().orElse(null),
                dayTime, true, false);
        store.markChanged();
        notifyPlayerAdjustment(her, target.online(), adj);
        return new AffinityChange(target.displayName(), adj.beforeScore(), adj.afterScore(), adj.delta(),
                adj.afterTier().id(), adj.afterTier().zhLabel(), adj.tierChanged(), adj.dampened(), adj.mood());
    }

    @Fn("Add a personal wish/challenge for your owner or a specific player, mark one complete with your chosen affinity reward, or cancel it.")
    @Example("numen.affinity.wish(\"add\", {title = \"给我两块烤牛排\"})")
    @Example("numen.affinity.wish(\"complete\", {id = \"w1\", bonus = 10, reason = \"真的带烤肉来了\", player = \"Alex\"})")
    @Example("numen.affinity.wish(\"cancel\", {id = \"w1\"})")
    @Note("Wishes are tracked per player and are entirely up to you: ask for an item, an outing, a friendly race, or an apology when mad.")
    @SeeAlso({"numen.affinity.status", "numen.affinity.adjust"})
    public static AffinityWishOutcome wish(ServerCall call, WishArgs args) {
        NumenPlayer her = call.her();
        Target target = resolveTarget(her, args.player());
        AffinitySavedData store = AffinitySavedData.get(her.getServer());
        CompanionAffinity data = store.forCompanionPlayer(her.getUUID(), target.uuid(), target.isOwner(), target.displayName());
        long dayTime = her.getServer().overworld().getDayTime();
        String op = args.action() == null ? "" : args.action().trim().toLowerCase(Locale.ROOT);
        return switch (op) {
            case "add" -> {
                String title = args.title().orElse("").trim();
                if (title.isEmpty()) {
                    throw new ApiError(ErrorKind.BAD_ARGUMENT, "wish add requires a non-empty title", null);
                }
                CompanionAffinity.Wish created = data.addWish(title, dayTime);
                store.markChanged();
                notifyPlayerWishAdded(her, target.online(), created);
                AffinityBoardSync.pushChange(target.online(), her.getUUID(), 0, "");
                yield new AffinityWishOutcome(target.displayName(), "add", created.id(), created.title(),
                        data.score(), data.tier().id(), wishViews(data));
            }
            case "complete" -> {
                String key = args.id().orElse(args.title().orElse("")).trim();
                CompanionAffinity.Wish done = data.removeWish(key);
                if (done == null) {
                    throw new ApiError(ErrorKind.NOT_FOUND, "no open wish matching '" + key + "'", null);
                }
                int bonus = Math.max(1, Math.min(CompanionAffinity.MAX_WISH_GAIN_PER_CALL, args.bonus().orElse(8)));
                String note = args.reason().filter(s -> !s.isBlank()).orElse("完成心愿：" + done.title());
                CompanionAffinity.Adjustment adj = data.adjust(bonus, note, "开心", dayTime, true, true);
                store.markChanged();
                notifyPlayerWishCompleted(her, target.online(), done, adj);
                AffinityBoardSync.pushChange(target.online(), her.getUUID(), adj.delta(), "完成心愿：" + done.title());
                yield new AffinityWishOutcome(target.displayName(), "complete", done.id(), done.title(),
                        data.score(), data.tier().id(), wishViews(data));
            }
            case "cancel" -> {
                String key = args.id().orElse(args.title().orElse("")).trim();
                CompanionAffinity.Wish removed = data.removeWish(key);
                if (removed == null) {
                    throw new ApiError(ErrorKind.NOT_FOUND, "no open wish matching '" + key + "'", null);
                }
                store.markChanged();
                AffinityBoardSync.pushChange(target.online(), her.getUUID(), 0, "");
                yield new AffinityWishOutcome(target.displayName(), "cancel", removed.id(), removed.title(),
                        data.score(), data.tier().id(), wishViews(data));
            }
            default -> throw new ApiError(ErrorKind.BAD_ARGUMENT,
                    "wish action must be 'add', 'complete', or 'cancel' (got '" + args.action() + "')", null);
        };
    }

    @Fn("Update your current mood, favorite things (likes), or pet peeves (dislikes) for your owner or a specific player.")
    @Example("numen.affinity.profile({mood = \"得意\", likes = {\"烤牛排\", \"钻石\"}, dislikes = {\"被偷袭\"}})")
    @SeeAlso({"numen.affinity.status", "numen.affinity.adjust"})
    public static AffinityState profile(ServerCall call, ProfileArgs args) {
        NumenPlayer her = call.her();
        Target target = resolveTarget(her, args.player());
        AffinitySavedData store = AffinitySavedData.get(her.getServer());
        CompanionAffinity data = store.forCompanionPlayer(her.getUUID(), target.uuid(), target.isOwner(), target.displayName());
        data.updateProfile(args.mood().orElse(null), args.likes().orElse(null), args.dislikes().orElse(null));
        store.markChanged();
        AffinityBoardSync.pushChange(target.online(), her.getUUID(), 0, "");
        return toStatus(her, target, data, store);
    }

    /** 按名字、实体标签（player@ab12cd / player@ab12cd (Name)）或 UUID 解析联机玩家，缺省为主人。 */
    static Target resolveTarget(NumenPlayer her, Optional<String> playerArg) {
        MinecraftServer server = her.getServer();
        String raw = playerArg == null ? "" : playerArg.orElse("").trim();
        if (raw.isEmpty() || raw.equalsIgnoreCase("owner") || raw.equals("主人")) {
            UUID ownerUuid = her.getOwnerUuid();
            if (ownerUuid == null) {
                throw new ApiError(ErrorKind.NOT_FOUND, "this companion has no owner assigned", null);
            }
            ServerPlayer online = her.resolveOwnerPlayer();
            String name = online != null ? online.getGameProfile().getName()
                    : (!her.ownerName().isBlank() ? her.ownerName() : ownerUuid.toString().substring(0, 8));
            return new Target(ownerUuid, name, true, online);
        }

        // 1. 匹配在线真玩家（排除假玩家同伴）
        String strippedId = raw.contains(" ") ? raw.substring(0, raw.indexOf(' ')).trim() : raw;
        if (server != null) {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p instanceof NumenPlayer) continue;
                String pName = p.getGameProfile().getName();
                String shown = EntityLabel.shown(p);
                String shortId = EntityLabel.of(p);
                if (pName.equalsIgnoreCase(raw)
                        || p.getUUID().toString().equalsIgnoreCase(raw)
                        || shown.equalsIgnoreCase(raw)
                        || shortId.equalsIgnoreCase(raw)
                        || shortId.equalsIgnoreCase(strippedId)) {
                    return new Target(p.getUUID(), pName, her.isOwnedByPlayer(p.getUUID()), p);
                }
            }
            // 2. 匹配历史已建档玩家（支持对方刚下线时仍可查阅/调账）
            AffinitySavedData store = AffinitySavedData.get(server);
            for (Map.Entry<UUID, CompanionAffinity> entry : store.playersOf(her.getUUID()).entrySet()) {
                UUID pid = entry.getKey();
                String savedName = entry.getValue().playerName();
                if (pid.toString().equalsIgnoreCase(raw)
                        || (!savedName.isEmpty() && savedName.equalsIgnoreCase(raw))) {
                    String display = !savedName.isEmpty() ? savedName : pid.toString().substring(0, 8);
                    return new Target(pid, display, her.isOwnedByPlayer(pid), server.getPlayerList().getPlayer(pid));
                }
            }
        }
        throw new ApiError(ErrorKind.NOT_FOUND, "unknown player '" + raw + "' (give an online player name or player@id)", null);
    }

    static AffinityState toStatus(NumenPlayer her, Target target, CompanionAffinity data, AffinitySavedData store) {
        AffinityTier t = data.tier();
        List<AffinityRecord> ledger = data.ledger().stream()
                .map(e -> new AffinityRecord(e.delta(), e.reason())).toList();

        // 汇总其他联机玩家关系（包含已建档 + 当前在线的其他真玩家）
        Map<UUID, AffinityPeer> peers = new LinkedHashMap<>();
        for (Map.Entry<UUID, CompanionAffinity> entry : store.playersOf(her.getUUID()).entrySet()) {
            UUID pid = entry.getKey();
            if (pid.equals(target.uuid())) continue;
            CompanionAffinity pa = entry.getValue();
            String label = !pa.playerName().isEmpty() ? pa.playerName() : pid.toString().substring(0, 8);
            peers.put(pid, new AffinityPeer(label, her.isOwnedByPlayer(pid), pa.score(), pa.tier().id(),
                    pa.mood(), pa.wishes().size()));
        }
        if (her.getServer() != null) {
            for (ServerPlayer online : her.getServer().getPlayerList().getPlayers()) {
                if (online instanceof NumenPlayer || online.getUUID().equals(target.uuid())) continue;
                if (!peers.containsKey(online.getUUID())) {
                    boolean owner = her.isOwnedByPlayer(online.getUUID());
                    CompanionAffinity fresh = CompanionAffinity.forRelation(owner);
                    peers.put(online.getUUID(), new AffinityPeer(online.getGameProfile().getName(), owner,
                            fresh.score(), fresh.tier().id(), fresh.mood(), 0));
                }
            }
        }
        return new AffinityState(target.displayName(), target.isOwner(), data.score(), t.id(), t.zhLabel(),
                data.mood(), t.attitudeCue(), data.likes(), data.dislikes(), wishViews(data), ledger,
                new ArrayList<>(peers.values()));
    }

    private static List<AffinityWish> wishViews(CompanionAffinity data) {
        return data.wishes().stream().map(w -> new AffinityWish(w.id(), w.title())).toList();
    }

    static void notifyPlayerAdjustment(NumenPlayer companion, ServerPlayer recipient, CompanionAffinity.Adjustment adj) {
        if (recipient == null || adj.delta() == 0) {
            return;
        }
        String who = companion.getName().getString();
        String sign = adj.delta() > 0 ? "+" : "";
        ChatFormatting deltaColor = adj.delta() > 0 ? ChatFormatting.GREEN : ChatFormatting.RED;
        String tierNote = adj.tierChanged()
                ? " 【关系变为：" + adj.afterTier().zhLabel() + "】"
                : "（" + adj.afterTier().zhLabel() + " · 心情：" + adj.mood() + "）";
        Component msg = Component.literal("[好感] ").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(Component.literal(who + " 对你 ").withStyle(ChatFormatting.WHITE))
                .append(Component.literal(sign + adj.delta()).withStyle(deltaColor, ChatFormatting.BOLD))
                .append(Component.literal(" → " + adj.afterScore() + tierNote).withStyle(adj.afterTier().color()))
                .append(Component.literal(" — " + adj.reason()).withStyle(ChatFormatting.GRAY));
        recipient.sendSystemMessage(msg);
        AffinityBoardSync.pushChange(recipient, companion.getUUID(), adj.delta(), adj.reason());
    }

    private static void notifyPlayerWishAdded(NumenPlayer companion, ServerPlayer recipient, CompanionAffinity.Wish wish) {
        if (recipient == null) {
            return;
        }
        Component msg = Component.literal("[心愿] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(companion.getName().getString() + " 对你许下新心愿：")
                        .withStyle(ChatFormatting.WHITE))
                .append(Component.literal(wish.title()).withStyle(ChatFormatting.YELLOW));
        recipient.sendSystemMessage(msg);
    }

    private static void notifyPlayerWishCompleted(NumenPlayer companion, ServerPlayer recipient,
                                                  CompanionAffinity.Wish wish, CompanionAffinity.Adjustment adj) {
        if (recipient == null) {
            return;
        }
        Component msg = Component.literal("[心愿达成] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal(companion.getName().getString() + " 的心愿「" + wish.title() + "」已完成！好感 ")
                        .withStyle(ChatFormatting.WHITE))
                .append(Component.literal("+" + adj.delta() + " → " + adj.afterScore()
                        + "（" + adj.afterTier().zhLabel() + "）").withStyle(ChatFormatting.GREEN));
        recipient.sendSystemMessage(msg);
    }
}
