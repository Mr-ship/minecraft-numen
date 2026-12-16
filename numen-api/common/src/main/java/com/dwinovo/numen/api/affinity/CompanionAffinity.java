package com.dwinovo.numen.api.affinity;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 一只同伴对某位特定玩家（主人或其他联机玩家）的独立情感档案：
 * <ul>
 *   <li>对创建/拥有它的主人默认初始满好感 {@value #DEFAULT_OWNER_SCORE}（死党/挚友）；</li>
 *   <li>对其他联机玩家默认初始一般好感 {@value #DEFAULT_OTHER_PLAYER_SCORE}（初识搭子）；</li>
 *   <li>下降干脆痛快（单次最多扣 {@value #MAX_LOSS_PER_CALL}），恢复克制防刷（低好感伤痕阻力 + 60 秒恢复冷却）；</li>
 *   <li>包含心情、喜好/雷点、最多 {@value #MAX_WISHES} 条独立心愿单与最近 {@value #MAX_LEDGER} 条恩怨小账本。</li>
 * </ul>
 *
 * <p>纯值对象 + NBT 序列化，随世界存档持久化，永不因对话上下文压缩而遗忘。
 */
public final class CompanionAffinity {

    public static final int MIN_SCORE = -100;
    public static final int MAX_SCORE = 100;
    /** 创建/拥有它的主人默认初始满好感（100 = 死党/挚友）。 */
    public static final int DEFAULT_OWNER_SCORE = 100;
    /** 其他联机玩家默认初始一般好感（15 = 搭子起步，需要自己处关系）。 */
    public static final int DEFAULT_OTHER_PLAYER_SCORE = 15;
    /** 向后兼容常量，等价于主人默认初始分。 */
    public static final int DEFAULT_SCORE = DEFAULT_OWNER_SCORE;
    /** 单次最大扣分幅度：伤害信任掉得干脆痛快。 */
    public static final int MAX_LOSS_PER_CALL = 30;
    /** 单次普通加分上限（信任健康时）。 */
    public static final int MAX_GAIN_PER_CALL = 8;
    /** 完成同伴亲口定下的心愿时单次加分上限（信任健康时）。 */
    public static final int MAX_WISH_GAIN_PER_CALL = 12;
    /** 信任受损线：低于该分数时（闹僵/冷淡/反目/敌对）恢复出现明显阻力，很难一口气哄好。 */
    public static final int SCARRED_THRESHOLD = 40;
    /** 信任受损期单次普通加分上限。 */
    public static final int SCARRED_MAX_GAIN = 5;
    /** 信任受损期完成心愿单次加分上限。 */
    public static final int SCARRED_MAX_WISH_GAIN = 8;
    /** 连续加分的冷却窗口（1200 刻 = 60 秒）：窗口内频繁刷礼物/道歉收益大幅衰减，最多 +2，杜绝秒回满。 */
    public static final long GAIN_COOLDOWN_TICKS = 1200L;
    public static final int COOLDOWN_MAX_GAIN = 2;
    public static final int MAX_WISHES = 3;
    public static final int MAX_LEDGER = 8;
    public static final int MAX_TRAITS = 6;
    public static final String DEFAULT_MOOD = "开心";
    public static final String DEFAULT_OTHER_MOOD = "平静";

    /** AI 自己定下的心愿/约定/赌约（完成与否完全由 AI 说了算）。 */
    public record Wish(String id, String title, long createdDayTime) {}

    /** 恩怨小账本条目：记录该玩家做过让同伴开心或记仇的具体事件。 */
    public record LedgerEntry(int delta, String reason, long dayTime) {}

    private int score;
    private String mood;
    private String playerName;
    private final List<String> likes;
    private final List<String> dislikes;
    private final List<Wish> wishes;
    private final List<LedgerEntry> ledger;
    private int nextWishSeq;
    /** 上一次正向加分时的世界游戏刻（用于防止短时间连刷秒哄满）。 */
    private long lastGainDayTime;

    public CompanionAffinity() {
        this(DEFAULT_OWNER_SCORE, DEFAULT_MOOD, "", List.of(), List.of(), List.of(), List.of(), 1, Long.MIN_VALUE);
    }

    public static CompanionAffinity forOwner() {
        return new CompanionAffinity(DEFAULT_OWNER_SCORE, DEFAULT_MOOD, "",
                List.of(), List.of(), List.of(), List.of(), 1, Long.MIN_VALUE);
    }

    public static CompanionAffinity forOtherPlayer() {
        return new CompanionAffinity(DEFAULT_OTHER_PLAYER_SCORE, DEFAULT_OTHER_MOOD, "",
                List.of(), List.of(), List.of(), List.of(), 1, Long.MIN_VALUE);
    }

    public static CompanionAffinity forRelation(boolean isOwner) {
        return isOwner ? forOwner() : forOtherPlayer();
    }

    public CompanionAffinity(int score, String mood, List<String> likes, List<String> dislikes,
                             List<Wish> wishes, List<LedgerEntry> ledger, int nextWishSeq) {
        this(score, mood, "", likes, dislikes, wishes, ledger, nextWishSeq, Long.MIN_VALUE);
    }

    public CompanionAffinity(int score, String mood, String playerName, List<String> likes, List<String> dislikes,
                             List<Wish> wishes, List<LedgerEntry> ledger, int nextWishSeq, long lastGainDayTime) {
        this.score = clampScore(score);
        this.mood = sanitizeShort(mood, DEFAULT_MOOD, 24);
        this.playerName = sanitizeShort(playerName, "", 48);
        this.likes = new ArrayList<>(sanitizeList(likes, MAX_TRAITS, 32));
        this.dislikes = new ArrayList<>(sanitizeList(dislikes, MAX_TRAITS, 32));
        this.wishes = new ArrayList<>(wishes == null ? List.of() : wishes);
        while (this.wishes.size() > MAX_WISHES) {
            this.wishes.remove(0);
        }
        this.ledger = new ArrayList<>(ledger == null ? List.of() : ledger);
        while (this.ledger.size() > MAX_LEDGER) {
            this.ledger.remove(0);
        }
        this.nextWishSeq = Math.max(1, nextWishSeq);
        this.lastGainDayTime = lastGainDayTime;
    }

    public static int clampScore(int value) {
        return Math.max(MIN_SCORE, Math.min(MAX_SCORE, value));
    }

    /** 根据当前好感状态与恢复冷却计算实际生效的增量（下降痛快、恢复克制不易刷满）。 */
    public int effectiveDelta(int rawDelta, long dayTime, boolean fromWish) {
        if (rawDelta == 0) {
            return 0;
        }
        if (rawDelta < 0) {
            return Math.max(-MAX_LOSS_PER_CALL, rawDelta);
        }
        boolean scarred = score < SCARRED_THRESHOLD;
        int cap = fromWish
                ? (scarred ? SCARRED_MAX_WISH_GAIN : MAX_WISH_GAIN_PER_CALL)
                : (scarred ? SCARRED_MAX_GAIN : MAX_GAIN_PER_CALL);
        int applied = Math.min(rawDelta, cap);
        if (lastGainDayTime != Long.MIN_VALUE && dayTime >= lastGainDayTime
                && (dayTime - lastGainDayTime) < GAIN_COOLDOWN_TICKS) {
            applied = Math.min(COOLDOWN_MAX_GAIN, Math.max(1, applied / 2));
        }
        return applied;
    }

    public int score() {
        return score;
    }

    public AffinityTier tier() {
        return AffinityTier.of(score);
    }

    public String mood() {
        return mood;
    }

    public String playerName() {
        return playerName;
    }

    public boolean rememberName(String name) {
        String clean = sanitizeShort(name, "", 48);
        if (clean.isEmpty() || clean.equals(this.playerName)) {
            return false;
        }
        this.playerName = clean;
        return true;
    }

    public List<String> likes() {
        return List.copyOf(likes);
    }

    public List<String> dislikes() {
        return List.copyOf(dislikes);
    }

    public List<Wish> wishes() {
        return List.copyOf(wishes);
    }

    public List<LedgerEntry> ledger() {
        return List.copyOf(ledger);
    }

    public long lastGainDayTime() {
        return lastGainDayTime;
    }

    /** 调整好感度并记入小账本；返回调整前后的关系档位变化信息。 */
    public Adjustment adjust(int rawDelta, String reason, String newMood, long dayTime, boolean clampStep) {
        return adjust(rawDelta, reason, newMood, dayTime, clampStep, false);
    }

    /** 调整好感度并记入小账本（{@code fromWish=true} 表示因完成心愿奖励，享有稍高的恢复上限）。 */
    public Adjustment adjust(int rawDelta, String reason, String newMood, long dayTime,
                             boolean clampStep, boolean fromWish) {
        AffinityTier beforeTier = tier();
        int beforeScore = score;
        int applied = clampStep ? effectiveDelta(rawDelta, dayTime, fromWish) : rawDelta;
        boolean dampened = clampStep && rawDelta > 0 && applied < rawDelta;
        score = clampScore(score + applied);
        int actualDelta = score - beforeScore;
        if (clampStep && rawDelta > 0 && applied > 0) {
            lastGainDayTime = dayTime;
        }
        if (newMood != null && !newMood.isBlank()) {
            mood = sanitizeShort(newMood, mood, 24);
        }
        String cleanReason = sanitizeShort(reason, rawDelta >= 0 ? "正面互动" : "负面互动", 80);
        if (actualDelta != 0 || (reason != null && !reason.isBlank())) {
            appendLedger(new LedgerEntry(actualDelta, cleanReason, dayTime));
        }
        return new Adjustment(beforeScore, score, actualDelta, beforeTier, tier(), mood, cleanReason, dampened);
    }

    /** 管理员/调试直接设定好感度分数。 */
    public Adjustment setScore(int targetScore, String reason, long dayTime) {
        int clamped = clampScore(targetScore);
        return adjust(clamped - score, reason, null, dayTime, false, false);
    }

    public void updateProfile(String newMood, List<String> newLikes, List<String> newDislikes) {
        if (newMood != null && !newMood.isBlank()) {
            mood = sanitizeShort(newMood, mood, 24);
        }
        if (newLikes != null) {
            likes.clear();
            likes.addAll(sanitizeList(newLikes, MAX_TRAITS, 32));
        }
        if (newDislikes != null) {
            dislikes.clear();
            dislikes.addAll(sanitizeList(newDislikes, MAX_TRAITS, 32));
        }
    }

    /** 新增一条心愿；若已满 {@value #MAX_WISHES} 条，替换最旧的一条。 */
    public Wish addWish(String title, long dayTime) {
        String clean = sanitizeShort(title, "", 72);
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("wish title cannot be empty");
        }
        String id = "w" + (nextWishSeq++);
        Wish created = new Wish(id, clean, dayTime);
        while (wishes.size() >= MAX_WISHES) {
            wishes.remove(0);
        }
        wishes.add(created);
        return created;
    }

    /** 按 id 或标题匹配移除一条心愿（完成或取消用）；找不到返回 null。 */
    public Wish removeWish(String idOrTitle) {
        if (idOrTitle == null || idOrTitle.isBlank()) {
            return null;
        }
        String needle = idOrTitle.trim();
        for (int i = 0; i < wishes.size(); i++) {
            Wish w = wishes.get(i);
            if (w.id().equalsIgnoreCase(needle) || w.title().equalsIgnoreCase(needle)) {
                return wishes.remove(i);
            }
        }
        return null;
    }

    private void appendLedger(LedgerEntry entry) {
        while (ledger.size() >= MAX_LEDGER) {
            ledger.remove(0);
        }
        ledger.add(entry);
    }

    public record Adjustment(int beforeScore, int afterScore, int delta,
                             AffinityTier beforeTier, AffinityTier afterTier,
                             String mood, String reason, boolean dampened) {
        public boolean tierChanged() {
            return beforeTier != afterTier;
        }
    }

    // ==================== 紧凑 XML 注入（供 <runtime_state> 使用） ====================

    public String toBodyStateXml() {
        return toElementXml("affinity", null, null, 3);
    }

    /** 多人联机关系表中的单行元素（<rel player="..." role="owner|other" .../>）。 */
    public String toPeerXml(String playerLabel, boolean isOwner) {
        return toElementXml("rel", playerLabel, isOwner ? "owner" : "other", 2);
    }

    private String toElementXml(String tagName, String playerLabel, String role, int maxRecent) {
        AffinityTier t = tier();
        StringBuilder sb = new StringBuilder();
        sb.append('<').append(tagName);
        if (playerLabel != null && !playerLabel.isBlank()) {
            sb.append(" player=\"").append(xmlAttr(playerLabel)).append('"');
        }
        if (role != null && !role.isBlank()) {
            sb.append(" role=\"").append(xmlAttr(role)).append('"');
        }
        sb.append(" score=\"").append(score)
                .append("\" tier=\"").append(t.id())
                .append("\" label=\"").append(xmlAttr(t.zhLabel()))
                .append("\" mood=\"").append(xmlAttr(mood)).append('"');
        if (!wishes.isEmpty()) {
            StringBuilder wb = new StringBuilder();
            for (int i = 0; i < wishes.size(); i++) {
                if (i > 0) wb.append("; ");
                Wish w = wishes.get(i);
                wb.append(w.id()).append(':').append(w.title());
            }
            sb.append(" wishes=\"").append(xmlAttr(wb.toString())).append('"');
        }
        if (!likes.isEmpty()) {
            sb.append(" likes=\"").append(xmlAttr(String.join(",", likes))).append('"');
        }
        if (!dislikes.isEmpty()) {
            sb.append(" dislikes=\"").append(xmlAttr(String.join(",", dislikes))).append('"');
        }
        if (!ledger.isEmpty() && maxRecent > 0) {
            StringBuilder lb = new StringBuilder();
            int from = Math.max(0, ledger.size() - maxRecent);
            for (int i = from; i < ledger.size(); i++) {
                if (i > from) lb.append(" | ");
                LedgerEntry e = ledger.get(i);
                if (e.delta() > 0) lb.append('+');
                lb.append(e.delta()).append(' ').append(e.reason());
            }
            sb.append(" recent=\"").append(xmlAttr(lb.toString())).append('"');
        }
        sb.append("/>");
        return sb.toString();
    }

    // ==================== NBT 持久化 ====================

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("score", score);
        tag.putString("mood", mood);
        if (!playerName.isEmpty()) {
            tag.putString("playerName", playerName);
        }
        tag.putInt("nextWishSeq", nextWishSeq);
        if (lastGainDayTime != Long.MIN_VALUE) {
            tag.putLong("lastGainDayTime", lastGainDayTime);
        }

        ListTag likesTag = new ListTag();
        likes.forEach(s -> likesTag.add(StringTag.valueOf(s)));
        tag.put("likes", likesTag);

        ListTag dislikesTag = new ListTag();
        dislikes.forEach(s -> dislikesTag.add(StringTag.valueOf(s)));
        tag.put("dislikes", dislikesTag);

        ListTag wishesTag = new ListTag();
        for (Wish w : wishes) {
            CompoundTag wt = new CompoundTag();
            wt.putString("id", w.id());
            wt.putString("title", w.title());
            wt.putLong("dayTime", w.createdDayTime());
            wishesTag.add(wt);
        }
        tag.put("wishes", wishesTag);

        ListTag ledgerTag = new ListTag();
        for (LedgerEntry e : ledger) {
            CompoundTag lt = new CompoundTag();
            lt.putInt("delta", e.delta());
            lt.putString("reason", e.reason());
            lt.putLong("dayTime", e.dayTime());
            ledgerTag.add(lt);
        }
        tag.put("ledger", ledgerTag);
        return tag;
    }

    public static CompanionAffinity load(CompoundTag tag) {
        if (tag == null) {
            return forOwner();
        }
        int score = tag.contains("score", Tag.TAG_INT) ? tag.getInt("score") : DEFAULT_OWNER_SCORE;
        String mood = tag.contains("mood", Tag.TAG_STRING) ? tag.getString("mood") : DEFAULT_MOOD;
        String playerName = tag.contains("playerName", Tag.TAG_STRING) ? tag.getString("playerName") : "";
        int nextSeq = tag.contains("nextWishSeq", Tag.TAG_INT) ? tag.getInt("nextWishSeq") : 1;
        long lastGain = tag.contains("lastGainDayTime", Tag.TAG_LONG) ? tag.getLong("lastGainDayTime") : Long.MIN_VALUE;

        List<String> likes = readStringList(tag.getList("likes", Tag.TAG_STRING));
        List<String> dislikes = readStringList(tag.getList("dislikes", Tag.TAG_STRING));

        List<Wish> wishes = new ArrayList<>();
        ListTag wishesTag = tag.getList("wishes", Tag.TAG_COMPOUND);
        for (int i = 0; i < wishesTag.size(); i++) {
            CompoundTag wt = wishesTag.getCompound(i);
            String id = wt.getString("id");
            String title = wt.getString("title");
            if (!id.isBlank() && !title.isBlank()) {
                wishes.add(new Wish(id, title, wt.getLong("dayTime")));
            }
        }

        List<LedgerEntry> ledger = new ArrayList<>();
        ListTag ledgerTag = tag.getList("ledger", Tag.TAG_COMPOUND);
        for (int i = 0; i < ledgerTag.size(); i++) {
            CompoundTag lt = ledgerTag.getCompound(i);
            ledger.add(new LedgerEntry(lt.getInt("delta"), lt.getString("reason"), lt.getLong("dayTime")));
        }

        return new CompanionAffinity(score, mood, playerName, likes, dislikes, wishes, ledger, nextSeq, lastGain);
    }

    private static List<String> readStringList(ListTag list) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            String s = list.getString(i);
            if (s != null && !s.isBlank()) {
                out.add(s);
            }
        }
        return out;
    }

    private static List<String> sanitizeList(List<String> raw, int maxItems, int maxChars) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String item : raw) {
            if (out.size() >= maxItems) break;
            String clean = sanitizeShort(item, "", maxChars);
            if (!clean.isEmpty() && !out.contains(clean)) {
                out.add(clean);
            }
        }
        return out;
    }

    private static String sanitizeShort(String raw, String fallback, int maxLen) {
        if (raw == null) return fallback;
        String trimmed = raw.replace('\n', ' ').replace('\r', ' ').trim();
        if (trimmed.isEmpty()) return fallback;
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String xmlAttr(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CompanionAffinity that)) return false;
        return score == that.score && nextWishSeq == that.nextWishSeq
                && lastGainDayTime == that.lastGainDayTime
                && Objects.equals(mood, that.mood)
                && Objects.equals(playerName, that.playerName)
                && Objects.equals(likes, that.likes)
                && Objects.equals(dislikes, that.dislikes)
                && Objects.equals(wishes, that.wishes)
                && Objects.equals(ledger, that.ledger);
    }

    @Override
    public int hashCode() {
        return Objects.hash(score, mood, playerName, likes, dislikes, wishes, ledger, nextWishSeq, lastGainDayTime);
    }
}
