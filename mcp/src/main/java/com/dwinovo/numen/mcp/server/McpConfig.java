package com.dwinovo.numen.mcp.server;

import com.dwinovo.numen.api.store.Io;
import com.dwinovo.numen.api.store.JsonDoc;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * 远程端点的服务器配置,{@code mcp_server.json}。没有这个文件就按默认值写一份。
 *
 * <ul>
 *   <li>{@code enabled} — 总开关,默认关(服主自己开);</li>
 *   <li>{@code host}/{@code port} — 端点绑在哪。默认只绑回环;开放给局域网或公网时端点是明文 HTTP,
 *       建议前面放反向代理加 HTTPS({@link #lanExposed});</li>
 *   <li>{@code call_timeout_seconds} — 一次 {@code tools/call} 最久等身体做完多久;</li>
 *   <li>{@code hidden_tools} — 不给外部大脑看的工具;</li>
 *   <li>{@code external_companions} — 外接大脑同伴白名单(同伴名或 UUID 数组);字段缺失或为 {@code null} 时向后兼容、允许接管全部同伴,
 *       显式为空数组 {@code []} 时不接管任何同伴;</li>
 *   <li>{@code limits} — 限流,见 {@link Limits}。</li>
 * </ul>
 * 谁能连不在这里:每张令牌带着自己的主人、作用域与身份({@link McpToken}),端点永远要令牌。
 */
public record McpConfig(
        boolean enabled,
        String host,
        int port,
        int callTimeoutSeconds,
        List<String> hiddenTools,
        List<String> externalCompanions,
        Limits limits) {

    public McpConfig {
        hiddenTools = hiddenTools == null ? List.of() : List.copyOf(hiddenTools);
        externalCompanions = normalizeCompanions(externalCompanions);
    }

    /** 向后兼容的六参构造器:{@code externalCompanions} 为 {@code null},维持全部接管。 */
    public McpConfig(boolean enabled, String host, int port, int callTimeoutSeconds,
                     List<String> hiddenTools, Limits limits) {
        this(enabled, host, port, callTimeoutSeconds, hiddenTools, null, limits);
    }

    /**
     * 限流。每张令牌限同时在飞的调用数与每分钟的调用数;总量是所有令牌加起来的上限,服主按机器的承受力调。
     * 长等待的 {@code get_events} 一次占一个并发名额(最长 50 秒),所以每张令牌的并发要留够同时驱动几只同伴的量。
     */
    public record Limits(int perTokenConcurrent, int perTokenPerMinute, int totalConcurrent, int totalPerMinute) {

        public static final Limits DEFAULT = new Limits(8, 240, 64, 1200);

        public Limits {
            if (perTokenConcurrent < 1 || perTokenPerMinute < 1 || totalConcurrent < 1 || totalPerMinute < 1) {
                throw new IllegalArgumentException("limits must be positive");
            }
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger("Numen");
    private static final List<String> DEFAULT_HIDDEN = List.of();
    /** 只绑回环。默认值,也是"没开局域网"时的地址。 */
    public static final String LOOPBACK = "127.0.0.1";
    /** 绑所有网卡——局域网里别的机器就能连上来了。 */
    public static final String ANY_HOST = "0.0.0.0";

    /** 读配置;没有就播一份默认的。读不懂就当关着,不带着一份读坏的表起服。 */
    public static McpConfig load(Path file, Io io) {
        try {
            JsonObject o = doc(file, io).read().orElse(null);
            if (o == null) {
                McpConfig def = disabledDefault();
                write(file, io, def);
                return def;
            }
            JsonObject lim = o.has("limits") && o.get("limits").isJsonObject() ? o.getAsJsonObject("limits")
                    : new JsonObject();
            Limits d = Limits.DEFAULT;
            return new McpConfig(
                    o.has("enabled") && o.get("enabled").getAsBoolean(),
                    strOr(o, "host", LOOPBACK),
                    o.has("port") ? o.get("port").getAsInt() : 8765,
                    o.has("call_timeout_seconds") ? o.get("call_timeout_seconds").getAsInt() : 300,
                    o.has("hidden_tools") ? strings(o, "hidden_tools") : DEFAULT_HIDDEN,
                    optionalStrings(o, "external_companions"),
                    new Limits(intOr(lim, "per_token_concurrent", d.perTokenConcurrent()),
                            intOr(lim, "per_token_per_minute", d.perTokenPerMinute()),
                            intOr(lim, "total_concurrent", d.totalConcurrent()),
                            intOr(lim, "total_per_minute", d.totalPerMinute())));
        } catch (RuntimeException ex) {
            LOG.warn("[numen-mcp] unreadable config {} — server disabled: {}", file, ex.toString());
            return disabledDefault();
        }
    }

    public boolean isHidden(String toolName) {
        return hiddenTools.contains(toolName);
    }

    /** 是否启用了外接大脑同伴白名单限制({@code false} = 字段缺失/未配置,维持向后兼容全部接管)。 */
    public boolean restrictsExternalCompanions() {
        return externalCompanions != null;
    }

    /**
     * 这只同伴是否允许被外接大脑(MCP)接管。
     * 字段缺失({@code externalCompanions == null})时始终返回 {@code true};
     * 显式配置了数组时,同伴 UUID(忽略大小写)或显示名(去首尾空白、忽略大小写)命中任一项才返回 {@code true}。
     */
    public boolean allowsExternalCompanion(UUID uuid, String name) {
        if (externalCompanions == null) {
            return true;
        }
        String idText = uuid == null ? null : uuid.toString();
        String trimmedName = name == null ? null : name.strip();
        if (trimmedName != null && trimmedName.isEmpty()) {
            trimmedName = null;
        }
        for (String entry : externalCompanions) {
            if (idText != null && entry.equalsIgnoreCase(idText)) {
                return true;
            }
            if (trimmedName != null && entry.equalsIgnoreCase(trimmedName)) {
                return true;
            }
        }
        return false;
    }

    /** 默认配置(关着)。 */
    public static McpConfig disabledDefault() {
        return new McpConfig(false, LOOPBACK, 8765, 300, DEFAULT_HIDDEN, null, Limits.DEFAULT);
    }

    public McpConfig withEnabled(boolean on) {
        return new McpConfig(on, host, port, callTimeoutSeconds, hiddenTools, externalCompanions, limits);
    }

    public McpConfig withEndpoint(String host, int port, int callTimeoutSeconds) {
        return new McpConfig(enabled, host, port, callTimeoutSeconds, hiddenTools, externalCompanions, limits);
    }

    public McpConfig withHiddenTools(List<String> hiddenTools) {
        return new McpConfig(enabled, host, port, callTimeoutSeconds, List.copyOf(hiddenTools), externalCompanions, limits);
    }

    /** 更新外接大脑同伴白名单({@code null} = 取消白名单限制,恢复向后兼容全部接管)。 */
    public McpConfig withExternalCompanions(List<String> externalCompanions) {
        return new McpConfig(enabled, host, port, callTimeoutSeconds, hiddenTools, externalCompanions, limits);
    }

    /** 绑的是回环之外吗——别的机器够得着,流量不再只在本机里走。 */
    public boolean lanExposed() {
        return !LOOPBACK.equals(host) && !"localhost".equalsIgnoreCase(host);
    }

    /** 写回配置文件:游戏内拨的开关要跨会话记住。 */
    public void save(Path file, Io io) {
        write(file, io, this);
    }

    private static void write(Path file, Io io, McpConfig cfg) {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", cfg.enabled());
        o.addProperty("host", cfg.host());
        o.addProperty("port", cfg.port());
        o.addProperty("call_timeout_seconds", cfg.callTimeoutSeconds());
        JsonArray hidden = new JsonArray();
        cfg.hiddenTools().forEach(hidden::add);
        o.add("hidden_tools", hidden);
        if (cfg.externalCompanions() != null) {
            JsonArray companions = new JsonArray();
            cfg.externalCompanions().forEach(companions::add);
            o.add("external_companions", companions);
        }
        JsonObject lim = new JsonObject();
        lim.addProperty("per_token_concurrent", cfg.limits().perTokenConcurrent());
        lim.addProperty("per_token_per_minute", cfg.limits().perTokenPerMinute());
        lim.addProperty("total_concurrent", cfg.limits().totalConcurrent());
        lim.addProperty("total_per_minute", cfg.limits().totalPerMinute());
        o.add("limits", lim);
        doc(file, io).write(o);
    }

    private static JsonDoc doc(Path file, Io io) {
        return new JsonDoc(file, JsonDoc.Format.of(1), io);
    }

    private static List<String> normalizeCompanions(List<String> raw) {
        if (raw == null) {
            return null;
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null) continue;
            String trimmed = item.strip();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return List.copyOf(out);
    }

    private static List<String> optionalStrings(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return null;
        }
        JsonElement el = o.get(key);
        if (!el.isJsonArray()) {
            throw new IllegalArgumentException(key + " must be a JSON array");
        }
        List<String> out = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(key + " entries must be strings");
            }
            out.add(item.getAsString());
        }
        return normalizeCompanions(out);
    }

    private static List<String> strings(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        if (o.has(key) && o.get(key).isJsonArray()) {
            for (JsonElement el : o.getAsJsonArray(key)) out.add(el.getAsString());
        }
        return List.copyOf(out);
    }

    private static int intOr(JsonObject o, String key, int fallback) {
        return o.has(key) ? o.get(key).getAsInt() : fallback;
    }

    private static String strOr(JsonObject o, String key, String fallback) {
        JsonElement el = o.get(key);
        return el == null || el.isJsonNull() ? fallback : el.getAsString();
    }
}
