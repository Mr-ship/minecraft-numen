package com.dwinovo.numen.api.config;

import com.dwinovo.numen.api.Constants;
import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.home.Homes;
import com.dwinovo.numen.api.platform.ServerLifecycle;
import com.dwinovo.numen.api.store.JsonDoc;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.server.MinecraftServer;

/**
 * 服务端安全反射层的可配置阈值与开关，落盘在 {@code config/numen/server/reflex.json}。
 *
 * <p>默认值偏保守，既能防止同伴在模型推理间隙被骷髅射杀、掉岩浆烧死或把珍贵镐子挖爆，
 * 又通过抢占时长上限与冷却避免长期抢占主人明确下达的指令。
 */
public final class ReflexConfig {

    public static final String FILE = "reflex.json";

    /** 默认半血阈值（50%，即 10/20 HP）。 */
    public static final double DEFAULT_LOW_HEALTH_RATIO = 0.50;
    /** 默认危急血量阈值（35%，即 7/20 HP）。 */
    public static final double DEFAULT_CRITICAL_HEALTH_RATIO = 0.35;
    /** 低血量时检测附近敌对生物的默认半径（格）。 */
    public static final double DEFAULT_LOW_HEALTH_HOSTILE_RADIUS = 16.0;
    /** 工具剩余耐久低于等于该值时停止挖掘并通知大脑换工具。 */
    public static final int DEFAULT_TOOL_DURABILITY_THRESHOLD = 5;
    /** 饱食度低于等于该值（默认 6，即无法疾跑的危险线）或受伤且饱食度 < 18 无法自然回血时自动补吃安全食物。 */
    public static final int DEFAULT_AUTO_EAT_HUNGER_THRESHOLD = 6;
    /** 连续彻底空闲达到该游戏刻数时立即递送实时感官快照唤醒同伴自主思考操控（100 刻 = 5 秒，确保永不闲置；0 表示关闭）。 */
    public static final int DEFAULT_IDLE_AUTONOMY_TICKS = 100;
    /** 单次安全反射最多抢占身体的时长（游戏刻，200 刻 = 10 秒）。 */
    public static final int DEFAULT_MAX_REFLEX_HOLD_TICKS = 200;
    /** 反射达到抢占上限后主动让位给原任务的冷却时间（游戏刻，60 刻 = 3 秒）。 */
    public static final int DEFAULT_REFLEX_COOLDOWN_TICKS = 60;

    /** 不可变配置快照；纯 JVM 可直接构造用于单测。 */
    public record Snapshot(
            double lowHealthRatio,
            double criticalHealthRatio,
            double lowHealthHostileRadius,
            int toolDurabilityThreshold,
            int maxReflexHoldTicks,
            int reflexCooldownTicks,
            boolean enableFireLavaEscape,
            boolean enableVitalSurvival,
            boolean enableToolDurabilityGuard,
            boolean enableShieldBlock,
            boolean enableEmergencyWall,
            int autoEatHungerThreshold,
            boolean enableMiningTierGuard,
            boolean enableAmbientPresence,
            int idleAutonomyTicks) {

        public static final Snapshot DEFAULTS = new Snapshot(
                DEFAULT_LOW_HEALTH_RATIO,
                DEFAULT_CRITICAL_HEALTH_RATIO,
                DEFAULT_LOW_HEALTH_HOSTILE_RADIUS,
                DEFAULT_TOOL_DURABILITY_THRESHOLD,
                DEFAULT_MAX_REFLEX_HOLD_TICKS,
                DEFAULT_REFLEX_COOLDOWN_TICKS,
                true,
                true,
                true,
                true,
                true,
                DEFAULT_AUTO_EAT_HUNGER_THRESHOLD,
                true,
                true,
                DEFAULT_IDLE_AUTONOMY_TICKS);

        /** 向后兼容的 11 参构造器：新字段沿用默认保守值。 */
        public Snapshot(
                double lowHealthRatio,
                double criticalHealthRatio,
                double lowHealthHostileRadius,
                int toolDurabilityThreshold,
                int maxReflexHoldTicks,
                int reflexCooldownTicks,
                boolean enableFireLavaEscape,
                boolean enableVitalSurvival,
                boolean enableToolDurabilityGuard,
                boolean enableShieldBlock,
                boolean enableEmergencyWall) {
            this(lowHealthRatio, criticalHealthRatio, lowHealthHostileRadius,
                    toolDurabilityThreshold, maxReflexHoldTicks, reflexCooldownTicks,
                    enableFireLavaEscape, enableVitalSurvival, enableToolDurabilityGuard,
                    enableShieldBlock, enableEmergencyWall,
                    DEFAULT_AUTO_EAT_HUNGER_THRESHOLD, true, true, DEFAULT_IDLE_AUTONOMY_TICKS);
        }

        public Snapshot {
            lowHealthRatio = clamp(lowHealthRatio, 0.1, 0.95);
            criticalHealthRatio = clamp(criticalHealthRatio, 0.05, lowHealthRatio);
            lowHealthHostileRadius = clamp(lowHealthHostileRadius, 4.0, 48.0);
            toolDurabilityThreshold = Math.max(1, Math.min(toolDurabilityThreshold, 500));
            maxReflexHoldTicks = Math.max(20, Math.min(maxReflexHoldTicks, 1200));
            reflexCooldownTicks = Math.max(0, Math.min(reflexCooldownTicks, 600));
            autoEatHungerThreshold = Math.max(0, Math.min(autoEatHungerThreshold, 19));
            idleAutonomyTicks = Math.max(0, Math.min(idleAutonomyTicks, 24000));
        }

        private static double clamp(double v, double min, double max) {
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                return min;
            }
            return Math.max(min, Math.min(max, v));
        }
    }

    private static volatile ReflexConfig active;
    private static volatile Snapshot testOverride;

    static {
        ServerLifecycle.onStarted(ReflexConfig::loadForServer);
        ServerLifecycle.onReloaded(ReflexConfig::reloadForServer);
        ServerLifecycle.onStopped(() -> active = null);
    }

    private final JsonDoc doc;
    private volatile Snapshot snapshot = Snapshot.DEFAULTS;

    public ReflexConfig(Home server) {
        this.doc = new JsonDoc(server.file(FILE), JsonDoc.Format.of(1), server.io());
        reload();
    }

    /** 当前生效的安全反射阈值快照（测试覆写 > 服务端配置 > 缺省保守值）。 */
    public static Snapshot current() {
        Snapshot override = testOverride;
        if (override != null) {
            return override;
        }
        ReflexConfig cfg = active;
        return cfg != null ? cfg.snapshot() : Snapshot.DEFAULTS;
    }

    /** 仅用于单测覆写当前快照；传入 {@code null} 恢复正常读取。 */
    public static void overrideForTest(Snapshot override) {
        testOverride = override;
    }

    private static void loadForServer(MinecraftServer server) {
        active = new ReflexConfig(Homes.of(server).server());
    }

    private static void reloadForServer(MinecraftServer server) {
        ReflexConfig cfg = active;
        if (cfg == null) {
            active = new ReflexConfig(Homes.of(server).server());
        } else {
            cfg.reload();
        }
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    /** 重读配置文件；若文件不存在则写出默认保守配置，读坏时回退默认值不阻断开服。 */
    public synchronized void reload() {
        snapshot = Snapshot.DEFAULTS;
        try {
            JsonObject root = doc.read().orElse(null);
            if (root == null) {
                doc.write(toJson(Snapshot.DEFAULTS));
                return;
            }
            snapshot = fromJson(root);
        } catch (RuntimeException unreadable) {
            Constants.LOG.warn("[numen-reflex] {} cannot be read, using default reflex settings: {}",
                    doc.file(), unreadable.toString());
            snapshot = Snapshot.DEFAULTS;
        }
    }

    /** 更新并落盘新的安全反射配置。 */
    public synchronized void save(Snapshot next) {
        this.snapshot = next == null ? Snapshot.DEFAULTS : next;
        doc.write(toJson(this.snapshot));
    }

    public static Snapshot fromJson(JsonObject o) {
        Snapshot d = Snapshot.DEFAULTS;
        return new Snapshot(
                doubleOr(o, "lowHealthRatio", d.lowHealthRatio()),
                doubleOr(o, "criticalHealthRatio", d.criticalHealthRatio()),
                doubleOr(o, "lowHealthHostileRadius", d.lowHealthHostileRadius()),
                intOr(o, "toolDurabilityThreshold", d.toolDurabilityThreshold()),
                intOr(o, "maxReflexHoldTicks", d.maxReflexHoldTicks()),
                intOr(o, "reflexCooldownTicks", d.reflexCooldownTicks()),
                boolOr(o, "enableFireLavaEscape", d.enableFireLavaEscape()),
                boolOr(o, "enableVitalSurvival", d.enableVitalSurvival()),
                boolOr(o, "enableToolDurabilityGuard", d.enableToolDurabilityGuard()),
                boolOr(o, "enableShieldBlock", d.enableShieldBlock()),
                boolOr(o, "enableEmergencyWall", d.enableEmergencyWall()),
                intOr(o, "autoEatHungerThreshold", d.autoEatHungerThreshold()),
                boolOr(o, "enableMiningTierGuard", d.enableMiningTierGuard()),
                boolOr(o, "enableAmbientPresence", d.enableAmbientPresence()),
                intOr(o, "idleAutonomyTicks", d.idleAutonomyTicks()));
    }

    public static JsonObject toJson(Snapshot s) {
        JsonObject o = new JsonObject();
        o.addProperty("lowHealthRatio", s.lowHealthRatio());
        o.addProperty("criticalHealthRatio", s.criticalHealthRatio());
        o.addProperty("lowHealthHostileRadius", s.lowHealthHostileRadius());
        o.addProperty("toolDurabilityThreshold", s.toolDurabilityThreshold());
        o.addProperty("maxReflexHoldTicks", s.maxReflexHoldTicks());
        o.addProperty("reflexCooldownTicks", s.reflexCooldownTicks());
        o.addProperty("enableFireLavaEscape", s.enableFireLavaEscape());
        o.addProperty("enableVitalSurvival", s.enableVitalSurvival());
        o.addProperty("enableToolDurabilityGuard", s.enableToolDurabilityGuard());
        o.addProperty("enableShieldBlock", s.enableShieldBlock());
        o.addProperty("enableEmergencyWall", s.enableEmergencyWall());
        o.addProperty("autoEatHungerThreshold", s.autoEatHungerThreshold());
        o.addProperty("enableMiningTierGuard", s.enableMiningTierGuard());
        o.addProperty("enableAmbientPresence", s.enableAmbientPresence());
        o.addProperty("idleAutonomyTicks", s.idleAutonomyTicks());
        return o;
    }

    private static double doubleOr(JsonObject o, String key, double fallback) {
        JsonElement el = o.get(key);
        return el instanceof JsonPrimitive p && p.isNumber() ? p.getAsDouble() : fallback;
    }

    private static int intOr(JsonObject o, String key, int fallback) {
        JsonElement el = o.get(key);
        return el instanceof JsonPrimitive p && p.isNumber() ? p.getAsInt() : fallback;
    }

    private static boolean boolOr(JsonObject o, String key, boolean fallback) {
        JsonElement el = o.get(key);
        return el instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : fallback;
    }
}
