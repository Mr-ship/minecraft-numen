package com.dwinovo.numen.api.client.hud;

import com.dwinovo.numen.api.client.ui.NumenToasts;
import com.dwinovo.numen.api.network.payload.AffinityBoardPayload;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端实时好感度看板状态缓存（由服务端 {@link AffinityBoardPayload} 按当前玩家视角定向推送）。
 */
public final class ClientAffinityBoard {

    /** 每次好感升降在看板卡片上持续高亮显示变动角标的时长（ms）。 */
    static final long FLASH_DURATION_MS = 5_000L;

    public record Flash(int delta, String reason, long atMs) {}

    private static volatile List<AffinityBoardPayload.Entry> entries = List.of();
    private static volatile boolean visible = true;
    private static final Map<UUID, Flash> FLASHES = new ConcurrentHashMap<>();

    private ClientAffinityBoard() {}

    public static void update(AffinityBoardPayload payload) {
        if (payload == null) {
            return;
        }
        long now = System.currentTimeMillis();
        List<AffinityBoardPayload.Entry> next = payload.entries() == null ? List.of() : List.copyOf(payload.entries());
        for (AffinityBoardPayload.Entry e : next) {
            if (e.lastDelta() != 0) {
                FLASHES.put(e.companionUuid(), new Flash(e.lastDelta(), e.lastReason(), now));
                String sign = e.lastDelta() > 0 ? "+" : "";
                String toast = e.companionName() + " 好感 " + sign + e.lastDelta()
                        + " → " + e.score() + "（" + e.tierLabel() + "）"
                        + (e.lastReason() != null && !e.lastReason().isBlank() ? " · " + e.lastReason() : "");
                try {
                    NumenHudToasts.push(
                            e.lastDelta() > 0 ? NumenToasts.Severity.INFO : NumenToasts.Severity.WARN,
                            toast);
                } catch (Throwable ignored) {
                    // 纯 JVM 单测环境无客户端 Toast 宿主时跳过
                }
            }
        }
        entries = next;
    }

    public static List<AffinityBoardPayload.Entry> entries() {
        return entries;
    }

    public static Flash activeFlash(UUID companionUuid, long nowMs) {
        if (companionUuid == null) return null;
        Flash f = FLASHES.get(companionUuid);
        if (f == null) return null;
        if (nowMs - f.atMs() > FLASH_DURATION_MS) {
            FLASHES.remove(companionUuid, f);
            return null;
        }
        return f;
    }

    public static boolean visible() {
        return visible;
    }

    public static void setVisible(boolean show) {
        visible = show;
    }

    public static boolean toggleVisible() {
        visible = !visible;
        return visible;
    }

    public static void clear() {
        entries = List.of();
        FLASHES.clear();
    }
}
