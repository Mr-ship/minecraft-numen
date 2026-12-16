package com.dwinovo.numen.api.affinity;

import com.dwinovo.numen.api.entity.NumenPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 世界级多人好感度持久化存储（按存档隔离，挂在主世界 {@code DimensionDataStorage} 下，键 {@value #DATA_NAME}）。
 *
 * <p>二层索引：{@code companionUuid -> (playerUuid -> CompanionAffinity)}，让同一只同伴对**每一位联机玩家**
 * 都维护完全独立的好感度、心情、喜好、心愿单与恩怨小账本：
 * <ul>
 *   <li>对创建/拥有它的主人默认初始满好感（{@value CompanionAffinity#DEFAULT_OWNER_SCORE}）；</li>
 *   <li>对其他联机朋友默认初始一般好感（{@value CompanionAffinity#DEFAULT_OTHER_PLAYER_SCORE}）。</li>
 * </ul>
 * 同时兼容旧单人存档格式（未带 {@code players} 子键的 NBT 自动迁移到主人名下）。
 */
public final class AffinitySavedData extends SavedData {

    private static final String DATA_NAME = "numen_affinity";
    private static final String KEY_COMPANIONS = "companions";
    private static final String KEY_PLAYERS = "players";

    private final Map<UUID, Map<UUID, CompanionAffinity>> byCompanion = new HashMap<>();
    /** 兼容旧单人格式：读入尚未绑定 ownerUuid 的单份档案，待首次按主人访问时自动迁入 {@link #byCompanion}。 */
    private final Map<UUID, CompanionAffinity> legacyByCompanion = new HashMap<>();

    public AffinitySavedData() {}

    public static AffinitySavedData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                AffinitySavedData::load, AffinitySavedData::new, DATA_NAME);
    }

    /** 获取同伴对其创建者（主人）的独立好感档案。 */
    public static CompanionAffinity of(NumenPlayer companion) {
        if (companion == null || companion.getServer() == null) {
            return CompanionAffinity.forOwner();
        }
        UUID ownerUuid = companion.getOwnerUuid();
        if (ownerUuid == null) {
            return CompanionAffinity.forOwner();
        }
        return get(companion.getServer()).forCompanionPlayer(
                companion.getUUID(), ownerUuid, true, companion.ownerName());
    }

    /** 获取同伴对指定玩家（主人或其他联机玩家）的独立好感档案；按是否为主人自动赋予对应初始分。 */
    public static CompanionAffinity of(NumenPlayer companion, UUID playerUuid, String playerName) {
        if (companion == null || companion.getServer() == null || playerUuid == null) {
            return CompanionAffinity.forOtherPlayer();
        }
        boolean isOwner = companion.isOwnedByPlayer(playerUuid);
        String name = (playerName != null && !playerName.isBlank())
                ? playerName
                : (isOwner ? companion.ownerName() : "");
        return get(companion.getServer()).forCompanionPlayer(companion.getUUID(), playerUuid, isOwner, name);
    }

    /** 只读查看该同伴对所有已建档玩家的好感表（不自动创建新条目）。 */
    public static Map<UUID, CompanionAffinity> knownOf(NumenPlayer companion) {
        if (companion == null || companion.getServer() == null) {
            return Map.of();
        }
        // 确保主人档位已初始化且旧存档已迁移
        of(companion);
        return get(companion.getServer()).playersOf(companion.getUUID());
    }

    /** 获取或创建某只同伴对某位玩家的独立档案（纯 JVM 单测可直接调用）。 */
    public CompanionAffinity forCompanionPlayer(UUID companionUuid, UUID playerUuid, boolean isOwner, String playerName) {
        Map<UUID, CompanionAffinity> map = byCompanion.computeIfAbsent(companionUuid, ignored -> new LinkedHashMap<>());
        CompanionAffinity existing = map.get(playerUuid);
        if (existing == null) {
            CompanionAffinity migrated = isOwner ? legacyByCompanion.remove(companionUuid) : null;
            existing = migrated != null ? migrated : CompanionAffinity.forRelation(isOwner);
            map.put(playerUuid, existing);
            setDirty();
        }
        if (playerName != null && !playerName.isBlank() && existing.rememberName(playerName)) {
            setDirty();
        }
        return existing;
    }

    /** 返回某只同伴目前已建档的所有玩家关系只读视图。 */
    public Map<UUID, CompanionAffinity> playersOf(UUID companionUuid) {
        Map<UUID, CompanionAffinity> map = byCompanion.get(companionUuid);
        return map == null ? Map.of() : Collections.unmodifiableMap(map);
    }

    /** 不建新档查询某只同伴对某位玩家是否已有档案。 */
    public CompanionAffinity peek(UUID companionUuid, UUID playerUuid) {
        Map<UUID, CompanionAffinity> map = byCompanion.get(companionUuid);
        return map == null ? null : map.get(playerUuid);
    }

    public void markChanged() {
        setDirty();
    }

    public void remove(UUID companionUuid) {
        boolean removed = byCompanion.remove(companionUuid) != null;
        removed |= legacyByCompanion.remove(companionUuid) != null;
        if (removed) {
            setDirty();
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        CompoundTag companionsTag = new CompoundTag();
        for (Map.Entry<UUID, Map<UUID, CompanionAffinity>> entry : byCompanion.entrySet()) {
            CompoundTag compNode = new CompoundTag();
            CompoundTag playersTag = new CompoundTag();
            for (Map.Entry<UUID, CompanionAffinity> pe : entry.getValue().entrySet()) {
                playersTag.put(pe.getKey().toString(), pe.getValue().save());
            }
            compNode.put(KEY_PLAYERS, playersTag);
            companionsTag.put(entry.getKey().toString(), compNode);
        }
        for (Map.Entry<UUID, CompanionAffinity> legacy : legacyByCompanion.entrySet()) {
            if (!companionsTag.contains(legacy.getKey().toString())) {
                companionsTag.put(legacy.getKey().toString(), legacy.getValue().save());
            }
        }
        tag.put(KEY_COMPANIONS, companionsTag);
        return tag;
    }

    public static AffinitySavedData load(CompoundTag tag) {
        AffinitySavedData data = new AffinitySavedData();
        CompoundTag companionsTag = tag.getCompound(KEY_COMPANIONS);
        for (String compKey : companionsTag.getAllKeys()) {
            UUID compUuid;
            try {
                compUuid = UUID.fromString(compKey);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            CompoundTag node = companionsTag.getCompound(compKey);
            if (node.contains(KEY_PLAYERS, Tag.TAG_COMPOUND)) {
                CompoundTag playersTag = node.getCompound(KEY_PLAYERS);
                Map<UUID, CompanionAffinity> perPlayer = new LinkedHashMap<>();
                for (String pKey : playersTag.getAllKeys()) {
                    try {
                        UUID pUuid = UUID.fromString(pKey);
                        perPlayer.put(pUuid, CompanionAffinity.load(playersTag.getCompound(pKey)));
                    } catch (IllegalArgumentException ignored) {
                        // 跳过损坏键
                    }
                }
                if (!perPlayer.isEmpty()) {
                    data.byCompanion.put(compUuid, perPlayer);
                }
            } else if (node.contains("score", Tag.TAG_INT)) {
                // 兼容旧单人格式，延后迁入主人 UUID 下
                data.legacyByCompanion.put(compUuid, CompanionAffinity.load(node));
            }
        }
        return data;
    }
}
