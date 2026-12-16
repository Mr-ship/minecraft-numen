package com.dwinovo.numen.api.affinity;

import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.event.NumenEvents;
import com.dwinovo.numen.api.platform.ServerLifecycle;
import com.dwinovo.numen.api.sdk.EntityLabel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多人联机好感度相关的服务端真实事件感知器（严格按「同伴 × 玩家」独立记账，绝不串账）：
 * <ul>
 *   <li>任意玩家打同伴 → 即时扣同伴对「该攻击者本人」的基础好感、切生气/炸毛心情、连击记账并立即发急件唤醒 AI；</li>
 *   <li>任意玩家扔物品被同伴捡起 → 发事件告知 AI 收到哪位玩家的赠物及其当前好感/心愿，由 AI 自行裁决；</li>
 *   <li>任意玩家帮同伴击杀近身敌怪 → 告知 AI 哪位玩家替你解围了，由 AI 自行决定是否涨好感；</li>
 *   <li>身体状态 XML：单人输出紧凑单行，联机多人自动列出主人 + 附近/熟识的其他玩家各自独立好感与心愿。</li>
 * </ul>
 */
public final class AffinityEvents {

    public static final String EVENT_KIND = "affinity_event";
    private static final long HIT_COOLDOWN_TICKS = 80L; // 4 秒内连打合并基础扣分，但计连击数
    private static final long GIFT_COOLDOWN_TICKS = 20L;
    private static final int BASE_HIT_PENALTY = -8;
    private static final int MAX_PEERS_IN_STATE = 6;
    private static final long ALLY_DANGER_COOLDOWN_TICKS = 600L; // 30 秒
    private static final long HOSTILE_NEAR_COOLDOWN_TICKS = 900L; // 45 秒
    public static final int ALLY_PROTECT_THRESHOLD = 60;
    public static final int HOSTILE_ALERT_THRESHOLD = -50;

    /** 按 (同伴UUID, 玩家UUID) 独立记录连击、送礼防刷与警戒冷却状态。 */
    private record PairKey(UUID companion, UUID player) {}

    private static final Map<PairKey, HitTracker> RECENT_HITS = new ConcurrentHashMap<>();
    private static final Map<PairKey, Long> LAST_GIFT_NOTIFY = new ConcurrentHashMap<>();
    private static final Map<PairKey, Long> LAST_ALLY_DANGER = new ConcurrentHashMap<>();
    private static final Map<PairKey, Long> LAST_HOSTILE_NEAR = new ConcurrentHashMap<>();

    static {
        ServerLifecycle.onStopped(() -> {
            RECENT_HITS.clear();
            LAST_GIFT_NOTIFY.clear();
            LAST_ALLY_DANGER.clear();
            LAST_HOSTILE_NEAR.clear();
        });
    }

    private AffinityEvents() {}

    private static final class HitTracker {
        long lastPenaltyTick = Long.MIN_VALUE;
        int streak;
    }

    /** 身体状态片段：<affinity .../>，挂在每次请求的 <runtime_state> 中；联机自动展示每位玩家的独立好感。 */
    public static String bodyStateFragment(NumenPlayer companion) {
        if (companion == null || companion.getServer() == null) {
            return "";
        }
        MinecraftServer server = companion.getServer();
        AffinitySavedData store = AffinitySavedData.get(server);
        UUID ownerUuid = companion.getOwnerUuid();
        CompanionAffinity ownerData = AffinitySavedData.of(companion);

        // 收集需要呈现的其他联机玩家（优先当前在线玩家，其次已有独立变动/心愿的历史玩家）
        Map<UUID, String> peerLabels = new LinkedHashMap<>();
        Map<UUID, CompanionAffinity> peerData = new LinkedHashMap<>();
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (online instanceof NumenPlayer) continue;
            if (ownerUuid != null && ownerUuid.equals(online.getUUID())) continue;
            if (peerLabels.size() >= MAX_PEERS_IN_STATE) break;
            CompanionAffinity existing = store.peek(companion.getUUID(), online.getUUID());
            CompanionAffinity shown = existing != null ? existing : CompanionAffinity.forOtherPlayer();
            peerLabels.put(online.getUUID(), EntityLabel.shown(online));
            peerData.put(online.getUUID(), shown);
        }
        for (Map.Entry<UUID, CompanionAffinity> entry : store.playersOf(companion.getUUID()).entrySet()) {
            UUID pid = entry.getKey();
            if ((ownerUuid != null && ownerUuid.equals(pid)) || peerLabels.containsKey(pid)) continue;
            if (peerLabels.size() >= MAX_PEERS_IN_STATE) break;
            CompanionAffinity pa = entry.getValue();
            if (pa.score() != CompanionAffinity.DEFAULT_OTHER_PLAYER_SCORE || !pa.wishes().isEmpty() || !pa.ledger().isEmpty()) {
                String label = !pa.playerName().isEmpty() ? pa.playerName() : pid.toString().substring(0, 8);
                peerLabels.put(pid, label);
                peerData.put(pid, pa);
            }
        }

        // 单人无其他玩家时保持极紧凑的一行 <affinity .../>
        if (peerLabels.isEmpty()) {
            return ownerData.toBodyStateXml();
        }
        ServerPlayer onlineOwner = companion.resolveOwnerPlayer();
        String ownerLabel = onlineOwner != null ? EntityLabel.shown(onlineOwner)
                : (!companion.ownerName().isBlank() ? companion.ownerName() : "owner");
        StringBuilder sb = new StringBuilder("<affinity>\n");
        sb.append(ownerData.toPeerXml(ownerLabel, true)).append('\n');
        for (Map.Entry<UUID, String> entry : peerLabels.entrySet()) {
            sb.append(peerData.get(entry.getKey()).toPeerXml(entry.getValue(), false)).append('\n');
        }
        sb.append("</affinity>");
        return sb.toString();
    }

    /** 供空闲自主心跳读取的简短好感与心愿提示（联机含附近朋友）。 */
    public static String idleSummary(NumenPlayer companion) {
        if (companion == null || companion.getServer() == null) {
            return "";
        }
        CompanionAffinity data = AffinitySavedData.of(companion);
        StringBuilder sb = new StringBuilder();
        sb.append("owner affinity ").append(data.score()).append(" (").append(data.tier().id())
                .append("/").append(data.tier().zhLabel()).append(", mood: ").append(data.mood()).append(")");
        if (!data.wishes().isEmpty()) {
            sb.append(", owner wishes: ");
            for (int i = 0; i < data.wishes().size(); i++) {
                if (i > 0) sb.append("; ");
                sb.append(data.wishes().get(i).title());
            }
        }
        return sb.toString();
    }

    /** 任意玩家（主人或联机朋友）攻击了同伴：即时扣同伴对「攻击者本人」的好感并立即发急件唤醒同伴。 */
    public static void onPlayerHurtCompanion(NumenPlayer companion, ServerPlayer attacker, float amount) {
        if (companion == null || attacker == null || attacker == companion || companion.getServer() == null) {
            return;
        }
        boolean isOwner = companion.isOwnedByPlayer(attacker.getUUID());
        String attackerName = attacker.getGameProfile().getName();
        long now = companion.level().getGameTime();
        long dayTime = companion.getServer().overworld().getDayTime();
        PairKey pair = new PairKey(companion.getUUID(), attacker.getUUID());
        HitTracker tracker = RECENT_HITS.computeIfAbsent(pair, ignored -> new HitTracker());
        if (now - tracker.lastPenaltyTick > 200L) {
            tracker.streak = 0;
        }
        tracker.streak++;
        int streak = tracker.streak;

        AffinitySavedData store = AffinitySavedData.get(companion.getServer());
        CompanionAffinity data = store.forCompanionPlayer(companion.getUUID(), attacker.getUUID(), isOwner, attackerName);
        String who = EntityLabel.shown(attacker);

        if ((now - tracker.lastPenaltyTick) >= HIT_COOLDOWN_TICKS) {
            tracker.lastPenaltyTick = now;
            int penalty = streak >= 3 ? -18 : (streak == 2 ? -12 : BASE_HIT_PENALTY);
            String mood = (data.score() + penalty <= -15 || streak >= 2) ? "炸毛" : "生气";
            CompanionAffinity.Adjustment adj = data.adjust(penalty,
                    streak >= 2 ? "连续打了我 " + streak + " 下" : "动手打了我", mood, dayTime, true);
            store.markChanged();
            AffinityApi.notifyPlayerAdjustment(companion, attacker, adj);
        }

        AffinityTier tier = data.tier();
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("action", "player_hit");
        attrs.put("by", who);
        attrs.put("owner", String.valueOf(isOwner));
        attrs.put("streak", String.valueOf(streak));
        attrs.put("affinity", String.valueOf(data.score()));
        attrs.put("tier", tier.id());

        String playerParam = isOwner ? "" : ", player = \"" + attackerName + "\"";
        String reactionHint = tier == AffinityTier.HOSTILE || tier == AffinityTier.RESENTFUL || streak >= 2
                ? "Your affinity toward " + attackerName + " is now " + data.score() + " (" + tier.zhLabel()
                        + "). You are totally within your rights to snap back, curse them out, keep distance, or fight back with minecraft.fight.attack(\""
                        + EntityLabel.of(attacker) + "\") — and adjust their standing with numen.affinity.adjust(..., {mood = \"炸毛\"" + playerParam + "})."
                : "Your affinity toward " + attackerName + " is now " + data.score() + " (" + tier.zhLabel()
                        + "). React genuinely in character (call them out, get mad, set an apology wish, or retaliate if they keep hitting you) and adjust their standing with numen.affinity.adjust"
                        + (isOwner ? "." : " (pass player = \"" + attackerName + "\").");

        String text = who + (isOwner ? " (your owner)" : " (another player)") + " just hit you for "
                + Math.round(amount * 10f) / 10f + " damage (hit #" + streak + "). " + reactionHint;
        NumenEvents.emit(companion, EVENT_KIND, attrs, text, true);
    }

    /** 同伴捡起了任意玩家扔出来的物品：实时告知 AI 赠物者身份与当前独立好感，由 AI 自行裁决。 */
    public static void onGiftPickedUp(NumenPlayer companion, ServerPlayer giver, ItemStack sample, int count) {
        if (companion == null || giver == null || giver == companion || sample == null || sample.isEmpty() || count <= 0) {
            return;
        }
        long now = companion.level().getGameTime();
        PairKey pair = new PairKey(companion.getUUID(), giver.getUUID());
        Long last = LAST_GIFT_NOTIFY.get(pair);
        boolean urgent = last == null || (now - last) >= GIFT_COOLDOWN_TICKS;
        LAST_GIFT_NOTIFY.put(pair, now);

        String itemId = BuiltInRegistries.ITEM.getKey(sample.getItem()).toString();
        String itemName = sample.getHoverName().getString();
        String giverName = giver.getGameProfile().getName();
        String who = EntityLabel.shown(giver);
        boolean isOwner = companion.isOwnedByPlayer(giver.getUUID());
        CompanionAffinity data = AffinitySavedData.of(companion, giver.getUUID(), giverName);

        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("action", "gift_received");
        attrs.put("from", who);
        attrs.put("owner", String.valueOf(isOwner));
        attrs.put("item", itemId);
        attrs.put("count", String.valueOf(count));
        attrs.put("affinity", String.valueOf(data.score()));

        String targetHint = isOwner ? "" : " (pass player = \"" + giverName + "\")";
        String text = who + (isOwner ? " (your owner)" : " (another player)") + " tossed you " + itemName + " (" + itemId
                + " x" + count + ") and you picked it up. Your current affinity toward " + giverName + " is "
                + data.score() + " (" + data.tier().zhLabel() + ", open wishes for them: "
                + (data.wishes().isEmpty() ? "none" : data.wishes().size())
                + "). Decide for yourself how you feel and use numen.affinity.adjust / numen.affinity.wish" + targetHint + " if you want.";
        NumenEvents.emit(companion, EVENT_KIND, attrs, text, urgent);
    }

    /** 任意联机玩家（主人或朋友）在同伴近旁击杀了敌对生物：告知 AI 自行判断是否致谢与涨好感。 */
    public static void onOwnerKilledNearbyHostile(NumenPlayer companion, Entity killed, LivingEntity killer) {
        if (companion == null || killer == null || !(killer instanceof ServerPlayer player) || player instanceof NumenPlayer) {
            return;
        }
        if (!(killed instanceof Enemy) || companion.distanceTo(killed) > 10.0) {
            return;
        }
        boolean isOwner = companion.isOwnedByPlayer(player.getUUID());
        String killerName = player.getGameProfile().getName();
        String who = EntityLabel.shown(player);
        String mobLabel = EntityLabel.shown(killed);
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("action", "player_helped_combat");
        attrs.put("by", who);
        attrs.put("owner", String.valueOf(isOwner));
        attrs.put("mob", mobLabel);
        String targetHint = isOwner ? "" : " (pass player = \"" + killerName + "\")";
        String text = who + (isOwner ? " (your owner)" : " (another player)") + " just killed " + mobLabel
                + " near you. If they helped bail you out, you may react and bump their affinity via numen.affinity.adjust" + targetHint + ".";
        NumenEvents.emit(companion, EVENT_KIND, attrs, text, false);
    }

    /** 联机中非主人玩家在公屏点名提到同伴或私聊同伴时，携带该玩家独立好感唤醒同伴自主回应。 */
    public static void onPlayerAddressedCompanion(NumenPlayer companion, ServerPlayer speaker, String text, boolean whisper) {
        if (companion == null || speaker == null || speaker == companion || speaker instanceof NumenPlayer
                || text == null || text.isBlank() || companion.getServer() == null) {
            return;
        }
        String speakerName = speaker.getGameProfile().getName();
        String who = EntityLabel.shown(speaker);
        CompanionAffinity data = AffinitySavedData.of(companion, speaker.getUUID(), speakerName);
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("action", whisper ? "player_whisper" : "player_addressed");
        attrs.put("from", who);
        attrs.put("owner", "false");
        attrs.put("affinity", String.valueOf(data.score()));
        attrs.put("tier", data.tier().id());
        String channel = whisper ? "whispered to you" : "called out to you in chat";
        String msg = who + " (another player, NOT your owner; your affinity toward " + speakerName + " is "
                + data.score() + "/" + data.tier().zhLabel() + ", mood: " + data.mood()
                + ", open wishes: " + data.wishes().size() + ") " + channel + ": \"" + text.trim()
                + "\". Decide completely on your own how to react based on your affinity with " + speakerName
                + " (help, chat, tease, refuse, set a wish, or snap back — pass player = \"" + speakerName
                + "\" if you adjust their affinity).";
        NumenEvents.emit(companion, EVENT_KIND, attrs, msg, true);
    }

    /** 纯判别：高好感（>= 60）盟友是否陷入危急需要主动支援。 */
    public static boolean isAllyInDanger(int score, float hpRatio, boolean onFire, int nearbyHostiles) {
        if (score < ALLY_PROTECT_THRESHOLD) {
            return false;
        }
        return hpRatio <= 0.35f || (hpRatio < 0.50f && (nearbyHostiles > 0 || onFire));
    }

    /** 纯判别：敌对（<= -50）玩家是否持武器贴近构成威胁。 */
    public static boolean isHostileThreat(int score, double distanceBlocks, boolean holdingWeapon) {
        return score <= HOSTILE_ALERT_THRESHOLD && distanceBlocks <= 7.0 && holdingWeapon;
    }

    /**
     * 每 2 秒巡检附近 14 格内的联机玩家：
     * <ul>
     *   <li>高好感（>= 60）主人或朋友血量告急时立刻急件唤醒同伴前去护主/救援/递食物药水；</li>
     *   <li>敌对（<= -50）玩家持武器贴近 7 格内时立刻急件警戒，让同伴戒备呛声或先下手反击。</li>
     * </ul>
     */
    public static void tickProximityAwareness(NumenPlayer companion) {
        if (companion == null || companion.isDeadOrDying() || companion.getServer() == null) {
            return;
        }
        if (!com.dwinovo.numen.api.seat.ServerSeats.occupied(companion.getUUID())) {
            return;
        }
        var level = companion.serverLevel();
        long now = level.getGameTime();
        int nearbyHostiles = level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                companion.getBoundingBox().inflate(14.0, 6.0, 14.0),
                m -> m.isAlive() && m instanceof Enemy).size();

        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            if (player instanceof NumenPlayer || !player.isAlive() || player.isSpectator()
                    || player.level() != level) {
                continue;
            }
            double dist = companion.distanceTo(player);
            if (dist > 14.0) {
                continue;
            }
            String playerName = player.getGameProfile().getName();
            boolean isOwner = companion.isOwnedByPlayer(player.getUUID());
            CompanionAffinity data = AffinitySavedData.of(companion, player.getUUID(), playerName);
            PairKey pair = new PairKey(companion.getUUID(), player.getUUID());
            float maxHp = Math.max(1f, player.getMaxHealth());
            float hpRatio = player.getHealth() / maxHp;

            if (isAllyInDanger(data.score(), hpRatio, player.isOnFire(), nearbyHostiles)) {
                Long last = LAST_ALLY_DANGER.get(pair);
                if (last == null || (now - last) >= ALLY_DANGER_COOLDOWN_TICKS) {
                    LAST_ALLY_DANGER.put(pair, now);
                    String who = EntityLabel.shown(player);
                    Map<String, String> attrs = new LinkedHashMap<>();
                    attrs.put("action", "ally_in_danger");
                    attrs.put("player", who);
                    attrs.put("owner", String.valueOf(isOwner));
                    attrs.put("affinity", String.valueOf(data.score()));
                    String text = "Your close " + (isOwner ? "owner " : "ally ") + who + " is in danger (~"
                            + Math.round(dist) + "m away, HP " + Math.round(player.getHealth()) + "/"
                            + Math.round(maxHp) + (player.isOnFire() ? ", on fire" : "")
                            + ", hostiles nearby: " + nearbyHostiles + "). Since you care about them (affinity "
                            + data.score() + "), rush in to cover them, fight off mobs, or toss food/healing potions!";
                    NumenEvents.emit(companion, EVENT_KIND, attrs, text, true);
                }
            } else if (isHostileThreat(data.score(), dist, isWeapon(player.getMainHandItem()))) {
                Long last = LAST_HOSTILE_NEAR.get(pair);
                if (last == null || (now - last) >= HOSTILE_NEAR_COOLDOWN_TICKS) {
                    LAST_HOSTILE_NEAR.put(pair, now);
                    String who = EntityLabel.shown(player);
                    String weapon = player.getMainHandItem().getHoverName().getString();
                    Map<String, String> attrs = new LinkedHashMap<>();
                    attrs.put("action", "hostile_player_near");
                    attrs.put("player", who);
                    attrs.put("affinity", String.valueOf(data.score()));
                    String text = "Heads up: " + who + " (whom you are HOSTILE toward, affinity " + data.score()
                            + ") just closed in to ~" + Math.round(dist) + "m holding " + weapon
                            + ". Stay on guard — call them out, keep distance, or strike first with minecraft.fight.attack(\""
                            + EntityLabel.of(player) + "\") if you want.";
                    NumenEvents.emit(companion, EVENT_KIND, attrs, text, true);
                }
            }
        }
    }

    private static boolean isWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var item = stack.getItem();
        return item instanceof SwordItem || item instanceof AxeItem || item instanceof BowItem
                || item instanceof CrossbowItem || item instanceof TridentItem;
    }

    public static void forget(UUID companionUuid) {
        RECENT_HITS.keySet().removeIf(k -> k.companion().equals(companionUuid));
        LAST_GIFT_NOTIFY.keySet().removeIf(k -> k.companion().equals(companionUuid));
        LAST_ALLY_DANGER.keySet().removeIf(k -> k.companion().equals(companionUuid));
        LAST_HOSTILE_NEAR.keySet().removeIf(k -> k.companion().equals(companionUuid));
    }
}
