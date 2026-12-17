package com.dwinovo.numen.api.selftune;

import com.dwinovo.numen.api.entity.NumenPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 游戏内零重启 AI 自我热调优持久化数据（落盘于存档 {@code data/numen_self_tune.dat}）。
 *
 * <p>支持内置大脑、外接云端 MCP 大脑（如 {@code muse}）与玩家指令 {@code /numen tune}
 * 在游戏运行中直接实时修改行为守则与自主思考心跳间隔，无需退出游戏或重新打包：
 * <ul>
 *   <li>{@link #globalRules}：对世界内所有同伴（所有出厂人设与自定义人设）立刻生效的最高优先级热规则；</li>
 *   <li>{@link #companionRules}：单只同伴自己的反思改进习惯与偏好；</li>
 *   <li>{@link #idleIntervalSeconds}：覆盖默认自主心跳间隔（秒，{@code 0} = 使用默认配置）。</li>
 * </ul>
 */
public final class SelfTuneSavedData extends SavedData {

    private static final String DATA_NAME = "numen_self_tune";
    private static final String KEY_GLOBAL = "globalRules";
    private static final String KEY_COMPANIONS = "companionRules";
    private static final String KEY_IDLE_SEC = "idleIntervalSeconds";

    public static final int MAX_RULES_PER_SCOPE = 16;
    public static final int MAX_RULE_CHARS = 180;
    public static final int MIN_IDLE_SECONDS = 2;
    public static final int MAX_IDLE_SECONDS = 120;

    private final List<String> globalRules = new ArrayList<>();
    private final Map<UUID, List<String>> companionRules = new LinkedHashMap<>();
    private int idleIntervalSeconds;

    public SelfTuneSavedData() {}

    public static SelfTuneSavedData get(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                SelfTuneSavedData::load, SelfTuneSavedData::new, DATA_NAME);
    }

    /** 读取当前世界热设定的空闲自主心跳刻数；未设定（0）时返回 {@code fallbackTicks}。 */
    public static int effectiveIdleTicks(MinecraftServer server, int fallbackTicks) {
        if (server == null) {
            return fallbackTicks;
        }
        int sec = get(server).idleIntervalSeconds();
        return sec > 0 ? sec * 20 : fallbackTicks;
    }

    public int idleIntervalSeconds() {
        return idleIntervalSeconds;
    }

    public int setIdleIntervalSeconds(int seconds) {
        int clamped = seconds <= 0 ? 0 : Math.max(MIN_IDLE_SECONDS, Math.min(MAX_IDLE_SECONDS, seconds));
        if (this.idleIntervalSeconds != clamped) {
            this.idleIntervalSeconds = clamped;
            setDirty();
        }
        return this.idleIntervalSeconds;
    }

    public List<String> globalRules() {
        return Collections.unmodifiableList(globalRules);
    }

    public List<String> companionRules(UUID companionUuid) {
        if (companionUuid == null) {
            return List.of();
        }
        List<String> list = companionRules.get(companionUuid);
        return list == null ? List.of() : Collections.unmodifiableList(list);
    }

    /** 添加一条热规则；相同文本自动去重，超出上限时淘汰最早一条。返回清洗后的规则文本。 */
    public String addRule(UUID companionUuid, boolean global, String rawRule) {
        String clean = sanitizeRule(rawRule);
        if (clean.isEmpty()) {
            return "";
        }
        List<String> list = global
                ? globalRules
                : companionRules.computeIfAbsent(companionUuid, ignored -> new ArrayList<>());
        String lower = clean.toLowerCase(Locale.ROOT);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).toLowerCase(Locale.ROOT).equals(lower)) {
                list.set(i, clean);
                setDirty();
                return clean;
            }
        }
        while (list.size() >= MAX_RULES_PER_SCOPE) {
            list.remove(0);
        }
        list.add(clean);
        setDirty();
        return clean;
    }

    /** 按 1-based 序号或关键词匹配移除一条热规则；成功返回被删原文，未找到返回 {@code null}。 */
    public String removeRule(UUID companionUuid, boolean global, String selector) {
        if (selector == null || selector.isBlank()) {
            return null;
        }
        List<String> list = global ? globalRules : companionRules.get(companionUuid);
        if (list == null || list.isEmpty()) {
            return null;
        }
        String key = selector.trim();
        try {
            int idx = Integer.parseInt(key) - 1;
            if (idx >= 0 && idx < list.size()) {
                String removed = list.remove(idx);
                setDirty();
                return removed;
            }
        } catch (NumberFormatException ignored) {
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).toLowerCase(Locale.ROOT).contains(lower)) {
                String removed = list.remove(i);
                setDirty();
                return removed;
            }
        }
        return null;
    }

    public void forgetCompanion(UUID companionUuid) {
        if (companionUuid != null && companionRules.remove(companionUuid) != null) {
            setDirty();
        }
    }

    /**
     * 每轮实时拼进 {@code <runtime_state>} 的热行为准则片段（内置大脑与云端外接大脑共用），
     * 写完下一秒即刻生效，无需退出游戏或重载。
     */
    public static String bodyStateFragment(NumenPlayer companion) {
        if (companion == null || companion.getServer() == null) {
            return "";
        }
        SelfTuneSavedData store = get(companion.getServer());
        List<String> globals = store.globalRules();
        List<String> personal = store.companionRules(companion.getUUID());
        int idleSec = store.idleIntervalSeconds();
        if (globals.isEmpty() && personal.isEmpty() && idleSec <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder("<self_directives");
        if (idleSec > 0) {
            sb.append(" idle_interval_s=\"").append(idleSec).append('"');
        }
        sb.append(">\n");
        if (!globals.isEmpty()) {
            sb.append("  <global_rules>\n");
            for (int i = 0; i < globals.size(); i++) {
                sb.append("    ").append(i + 1).append(". ").append(escape(globals.get(i))).append('\n');
            }
            sb.append("  </global_rules>\n");
        }
        if (!personal.isEmpty()) {
            sb.append("  <personal_rules>\n");
            for (int i = 0; i < personal.size(); i++) {
                sb.append("    ").append(i + 1).append(". ").append(escape(personal.get(i))).append('\n');
            }
            sb.append("  </personal_rules>\n");
        }
        sb.append("</self_directives>");
        return sb.toString();
    }

    private static String sanitizeRule(String raw) {
        if (raw == null) {
            return "";
        }
        String collapsed = raw.replace('\r', ' ').replace('\n', ' ').trim().replaceAll("\\s+", " ");
        return collapsed.length() > MAX_RULE_CHARS ? collapsed.substring(0, MAX_RULE_CHARS) : collapsed;
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putInt(KEY_IDLE_SEC, idleIntervalSeconds);
        ListTag gList = new ListTag();
        for (String r : globalRules) {
            gList.add(StringTag.valueOf(r));
        }
        tag.put(KEY_GLOBAL, gList);
        CompoundTag cMap = new CompoundTag();
        for (Map.Entry<UUID, List<String>> e : companionRules.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            ListTag pList = new ListTag();
            for (String r : e.getValue()) {
                pList.add(StringTag.valueOf(r));
            }
            cMap.put(e.getKey().toString(), pList);
        }
        tag.put(KEY_COMPANIONS, cMap);
        return tag;
    }

    public static SelfTuneSavedData load(CompoundTag tag) {
        SelfTuneSavedData data = new SelfTuneSavedData();
        data.idleIntervalSeconds = tag.getInt(KEY_IDLE_SEC);
        ListTag gList = tag.getList(KEY_GLOBAL, Tag.TAG_STRING);
        for (int i = 0; i < gList.size() && data.globalRules.size() < MAX_RULES_PER_SCOPE; i++) {
            String s = sanitizeRule(gList.getString(i));
            if (!s.isEmpty()) data.globalRules.add(s);
        }
        CompoundTag cMap = tag.getCompound(KEY_COMPANIONS);
        for (String key : cMap.getAllKeys()) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            ListTag pList = cMap.getList(key, Tag.TAG_STRING);
            List<String> rules = new ArrayList<>();
            for (int i = 0; i < pList.size() && rules.size() < MAX_RULES_PER_SCOPE; i++) {
                String s = sanitizeRule(pList.getString(i));
                if (!s.isEmpty()) rules.add(s);
            }
            if (!rules.isEmpty()) {
                data.companionRules.put(uuid, rules);
            }
        }
        return data;
    }
}
