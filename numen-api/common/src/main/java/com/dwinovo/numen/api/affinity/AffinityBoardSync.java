package com.dwinovo.numen.api.affinity;

import com.dwinovo.numen.api.entity.NumenPlayer;
import com.dwinovo.numen.api.network.NumenNetwork;
import com.dwinovo.numen.api.network.payload.AffinityBoardPayload;
import com.dwinovo.numen.api.platform.ServerLifecycle;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端 → 客户端好感度看板同步器：为每位在线真玩家生成一份**属于他自己视角**的在线同伴好感度看板。
 *
 * <p>内置按玩家指纹去重（常规心跳未变化时不发包，零带宽浪费）；当好感度或心愿刚发生明确变动时
 * 调用 {@link #pushChange} 立即附带 {@code delta/reason} 强制推包，驱动客户端 HUD 动画高亮与变动提示。
 */
public final class AffinityBoardSync {

    private static final Map<UUID, Integer> LAST_HASH = new ConcurrentHashMap<>();

    static {
        ServerLifecycle.onStopped(LAST_HASH::clear);
    }

    private AffinityBoardSync() {}

    /** 常规周期同步（内容无变化时自动跳过）。 */
    public static void syncPlayer(ServerPlayer viewer, boolean force) {
        if (viewer == null || viewer instanceof NumenPlayer || viewer.getServer() == null) {
            return;
        }
        AffinityBoardPayload payload = buildPayload(viewer.getServer(), viewer, null, 0, "");
        int hash = payload.hashCode();
        Integer prev = LAST_HASH.get(viewer.getUUID());
        if (!force && Objects.equals(prev, hash)) {
            return;
        }
        LAST_HASH.put(viewer.getUUID(), hash);
        NumenNetwork.sendToPlayer(viewer, payload);
    }

    /** 同伴好感度/心情/心愿发生即时变更时，立即强制推给对应玩家并附带本次变动值与原因。 */
    public static void pushChange(ServerPlayer viewer, UUID changedCompanion, int delta, String reason) {
        if (viewer == null || viewer instanceof NumenPlayer || viewer.getServer() == null) {
            return;
        }
        AffinityBoardPayload payload = buildPayload(viewer.getServer(), viewer, changedCompanion,
                delta, reason == null ? "" : reason);
        // 同步缓存无 delta 版本的指纹，避免下一拍周期检查误判无变化或重复刷新
        AffinityBoardPayload steady = buildPayload(viewer.getServer(), viewer, null, 0, "");
        LAST_HASH.put(viewer.getUUID(), steady.hashCode());
        NumenNetwork.sendToPlayer(viewer, payload);
    }

    /** 服务端周期同步全部在线真玩家（每 40 刻由心跳调用一次，内部已做指纹去重）。 */
    public static void syncAll(MinecraftServer server, boolean force) {
        if (server == null) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player instanceof NumenPlayer)) {
                syncPlayer(player, force);
            }
        }
    }

    public static void forgetPlayer(UUID playerUuid) {
        if (playerUuid != null) {
            LAST_HASH.remove(playerUuid);
        }
    }

    private static AffinityBoardPayload buildPayload(MinecraftServer server, ServerPlayer viewer,
                                                     UUID changedCompanion, int delta, String reason) {
        AffinitySavedData store = AffinitySavedData.get(server);
        UUID viewerUuid = viewer.getUUID();
        String viewerName = viewer.getGameProfile().getName();
        List<AffinityBoardPayload.Entry> entries = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!(p instanceof NumenPlayer companion) || companion.isRemoved()) {
                continue;
            }
            boolean isOwner = companion.isOwnedByPlayer(viewerUuid);
            CompanionAffinity aff = isOwner
                    ? store.forCompanionPlayer(companion.getUUID(), viewerUuid, true, viewerName)
                    : store.peek(companion.getUUID(), viewerUuid);
            // 联机场景：同维度 64 格内或已有交互记录的同伴直接进看板；纯陌生远端同伴暂不强行建档，默认展示中立初始 15
            if (aff == null) {
                if (companion.level() != viewer.level() || companion.distanceToSqr(viewer) > 64.0 * 64.0) {
                    continue;
                }
                aff = CompanionAffinity.forOtherPlayer();
            }
            List<CompanionAffinity.Wish> wishes = aff.wishes();
            String topWish = wishes.isEmpty() ? "" : wishes.get(0).title();
            boolean isChanged = changedCompanion != null && changedCompanion.equals(companion.getUUID());
            entries.add(new AffinityBoardPayload.Entry(
                    companion.getUUID(),
                    companion.getName().getString(),
                    aff.score(),
                    aff.tier().id(),
                    aff.tier().zhLabel(),
                    aff.mood(),
                    topWish,
                    wishes.size(),
                    isOwner,
                    isChanged ? delta : 0,
                    isChanged ? reason : ""));
        }
        // 主人同伴排前，再按自定义名字排序，看板顺序稳定不跳动
        entries.sort(Comparator.comparing(AffinityBoardPayload.Entry::isOwner).reversed()
                .thenComparing(AffinityBoardPayload.Entry::companionName));
        if (entries.size() > AffinityBoardPayload.MAX_ENTRIES) {
            entries = entries.subList(0, AffinityBoardPayload.MAX_ENTRIES);
        }
        return new AffinityBoardPayload(List.copyOf(entries));
    }
}
