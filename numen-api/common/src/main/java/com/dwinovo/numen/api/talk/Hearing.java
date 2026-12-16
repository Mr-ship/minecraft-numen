package com.dwinovo.numen.api.talk;

import com.dwinovo.numen.api.affinity.AffinityEvents;
import com.dwinovo.numen.api.agent.inbox.EventQueue;
import com.dwinovo.numen.api.agent.inbox.EventTypes;
import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.sdk.EntityLabel;
import com.dwinovo.numen.api.seat.ServerSeats;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;
import java.util.UUID;

/**
 * 原版私信（{@code /msg}、{@code /tell}、{@code /w}）与联机近距离公屏点名怎么到她的座位：
 * <ul>
 *   <li>主人私聊或在 24 格内公屏点名喊她 → 直接作为主人的话唤醒；</li>
 *   <li>其他联机玩家私聊或在 24 格内公屏点名喊她 → 通过 {@link AffinityEvents#onPlayerAddressedCompanion}
 *       携带该玩家独立好感度唤醒，交由 AI 结合关系自主决定怎么回应（绝不误当主人，也不响应假玩家避免互聊死循环）。</li>
 * </ul>
 *
 * <p>线程:服务端主线程。
 */
public final class Hearing {

    /** 公屏点名听见半径（格）。 */
    public static final double PUBLIC_HEAR_RADIUS = 24.0;

    private Hearing() {}

    /**
     * 原版 {@code /msg}(与 {@code /tell}、{@code /w})发给她的话。
     */
    public static void whisper(NumenPlayer companion, UUID sender, String senderName, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        String who = EntityLabel.shown(sender, senderName);
        if (companion.isOwnedByPlayer(sender)) {
            ServerSeats.hear(companion.getUUID(),
                    EventQueue.said(text, ServerSeats.dayTime(), who, null, System.currentTimeMillis()));
            return;
        }
        ServerPlayer player = companion.getServer() == null ? null
                : companion.getServer().getPlayerList().getPlayer(sender);
        if (player != null && !(player instanceof NumenPlayer)) {
            AffinityEvents.onPlayerAddressedCompanion(companion, player, text, true);
        } else {
            ServerSeats.tell(companion.getUUID(), EventTypes.TALK,
                    "[" + who + " → " + companion.getName().getString() + "] " + text);
        }
    }

    /**
     * 联机公屏聊天：只处理同维度 24 格内真实玩家（非假玩家同伴）明确点名提到这只同伴名字的消息。
     */
    public static void publicChat(NumenPlayer companion, ServerPlayer sender, String text) {
        if (companion == null || sender == null || sender == companion || sender instanceof NumenPlayer
                || text == null || text.isBlank()) {
            return;
        }
        if (sender.level() != companion.level() || companion.distanceTo(sender) > PUBLIC_HEAR_RADIUS) {
            return;
        }
        if (!mentionsCompanion(text, companion.getName().getString())) {
            return;
        }
        if (companion.isOwnedByPlayer(sender.getUUID())) {
            String who = EntityLabel.shown(sender);
            ServerSeats.hear(companion.getUUID(),
                    EventQueue.said(text, ServerSeats.dayTime(), who, null, System.currentTimeMillis()));
        } else {
            AffinityEvents.onPlayerAddressedCompanion(companion, sender, text, false);
        }
    }

    /**
     * 判断公屏一句话是否明确点名提到这只同伴：
     * <ul>
     *   <li>中文名（含非 ASCII 字符）：忽略大小写直接匹配（如“老墨帮我看看”“@团子 来一下”）；</li>
     *   <li>纯英文/数字名：忽略大小写匹配完整词边界（如“muse come here”“@muse, hi”命中，但“amusement”不误伤）。</li>
     * </ul>
     */
    public static boolean mentionsCompanion(String text, String companionName) {
        if (text == null || companionName == null) {
            return false;
        }
        String needle = companionName.trim();
        if (needle.isEmpty()) {
            return false;
        }
        String hayLower = text.toLowerCase(Locale.ROOT);
        String needleLower = needle.toLowerCase(Locale.ROOT);
        boolean asciiWord = isAsciiWord(needleLower);
        int from = 0;
        while (true) {
            int idx = hayLower.indexOf(needleLower, from);
            if (idx < 0) {
                return false;
            }
            if (!asciiWord) {
                return true;
            }
            boolean leftOk = idx == 0 || !isAsciiAlphaNum(hayLower.charAt(idx - 1));
            int end = idx + needleLower.length();
            boolean rightOk = end >= hayLower.length() || !isAsciiAlphaNum(hayLower.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            from = idx + 1;
        }
    }

    private static boolean isAsciiWord(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 128) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlphaNum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
    }
}
