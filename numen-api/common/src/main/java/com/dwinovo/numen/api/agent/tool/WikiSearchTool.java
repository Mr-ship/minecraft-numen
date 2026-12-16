package com.dwinovo.numen.api.agent.tool;

import com.dwinovo.numen.api.agent.llm.ToolOutcome;
import com.dwinovo.numen.api.knowledge.McWikiIndex;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;

/**
 * 离线查询内置中文 Minecraft 权威机制知识库（14 个核心机制专题 + 精确数值表 + AI 常见错误避坑表）。
 * 平时零常驻上下文消耗，内置大脑与外接 MCP 大脑均可随时调用。
 */
public final class WikiSearchTool implements NumenTool {

    public static final String NAME = "WikiSearch";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "Search the built-in offline Minecraft mechanics knowledge base (14 topics: farming, animals, hunger/food, "
                + "crafting/smelting, mining/ores/durability, combat/mobs/shield, world physics/lava/bed, redstone, "
                + "enchanting/anvil, villagers/trading, nether/end, fishing/brewing, plus common AI mistakes). "
                + "Use command='search' with query (Chinese or English keywords), command='topic' for a chapter's "
                + "summary and mistakes, or command='list' to see all topics. Check here instead of guessing game numbers.";
    }

    @Override
    public ToolHints hints() {
        return ToolHints.reads("Search Minecraft knowledge");
    }

    @Override
    public Map<String, Object> parameterSchema() {
        return Schema.object()
                .enumStr("command", "search by keywords, read a topic summary, or list all topics.", "search", "topic", "list")
                .optionalString("query", "Keywords in Chinese or English (required for command='search'), e.g. '钻石 Y层' or 'creeper damage'.")
                .optionalString("topic", "Topic id or keyword (required for command='topic'), e.g. '11_mining_tools' or 'mining'.")
                .optionalInteger("max_chars", "Maximum characters to return (500-4000, default 2200).", 500, 4000)
                .build();
    }

    @Override
    public String summary(JsonObject args) {
        String cmd = text(args, "command");
        String q = text(args, "query");
        String t = text(args, "topic");
        if (q != null && !q.isBlank()) {
            return q.strip();
        }
        if (t != null && !t.isBlank()) {
            return t.strip();
        }
        return cmd == null ? "" : cmd;
    }

    @Override
    public void invoke(ToolCall call) {
        try {
            JsonObject args = call.args();
            String command = text(args, "command");
            int maxChars = intOr(args, "max_chars", McWikiIndex.DEFAULT_MAX_CHARS);
            McWikiIndex index = McWikiIndex.instance();
            String answer = switch (command == null ? "" : command) {
                case "list" -> index.listTopics();
                case "topic" -> index.readTopic(text(args, "topic"), maxChars);
                case "search" -> index.search(text(args, "query"), McWikiIndex.DEFAULT_LIMIT, maxChars);
                default -> throw new IllegalArgumentException("command must be search, topic, or list");
            };
            call.complete(ToolOutcome.success(answer));
        } catch (IllegalArgumentException bad) {
            call.complete(ToolOutcome.failure(bad.getMessage()));
        }
    }

    private static String text(JsonObject args, String key) {
        JsonElement el = args.get(key);
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (!(el instanceof JsonPrimitive p) || !p.isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return p.getAsString();
    }

    private static int intOr(JsonObject args, String key, int fallback) {
        JsonElement el = args.get(key);
        if (el == null || el.isJsonNull()) {
            return fallback;
        }
        if (!(el instanceof JsonPrimitive p) || !p.isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return p.getAsInt();
    }
}
