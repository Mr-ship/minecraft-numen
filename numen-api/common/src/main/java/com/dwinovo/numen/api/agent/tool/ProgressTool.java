package com.dwinovo.numen.api.agent.tool;

import com.dwinovo.numen.api.agent.llm.ToolOutcome;
import com.dwinovo.numen.api.agent.memory.CompanionProgress;
import com.dwinovo.numen.api.sdk.ClientContext;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 读写当前同伴的持久任务检查点。 */
public final class ProgressTool implements NumenTool {
    public static final String NAME = "Progress";

    @Override public String name() { return NAME; }
    @Override public String description() {
        return "Persist your goal, phase, key coordinates, inventory highlights and next step across compaction and "
                + "reconnections. command read shows the checkpoint; update replaces only supplied fields (empty "
                + "strings/collections clear them); clear removes the checkpoint. Never store secrets.";
    }
    @Override public ToolHints hints() { return new ToolHints("Keep progress", false, true, true, false); }
    @Override public Map<String, Object> parameterSchema() {
        Map<String, Object> schema = Schema.object().enumStr("command", "Read, update or clear.", "read", "update", "clear")
                .optionalString("goal", "Current goal.").optionalString("phase", "Current phase.")
                .optionalStringArray("inventory_highlights", "Important items and amounts.")
                .optionalString("next_step", "What to do next.").build();
        @SuppressWarnings("unchecked") Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        properties.put("key_locations", Map.of("type", "object", "description", "Place names mapped to coordinates or notes.",
                "additionalProperties", Map.of("type", "string")));
        return schema;
    }
    @Override public String summary(JsonObject args) { return text(args, "command") == null ? "" : text(args, "command"); }

    @Override public void invoke(ToolCall call) {
        try {
            if (!(call.ctx() instanceof ClientContext context) || context.progress() == null)
                throw new IllegalArgumentException("progress is unavailable for this companion");
            CompanionProgress progress = context.progress();
            JsonObject args = call.args();
            String command = text(args, "command");
            switch (command == null ? "" : command) {
                case "read" -> { }
                case "clear" -> progress.clear();
                case "update" -> {
                    Map<String, String> locations = null;
                    JsonElement value = args.get("key_locations");
                    if (value != null && !value.isJsonNull()) {
                        if (!value.isJsonObject()) throw new IllegalArgumentException("key_locations must be an object");
                        locations = new LinkedHashMap<>();
                        for (var entry : value.getAsJsonObject().entrySet())
                            locations.put(entry.getKey(), string(entry.getValue(), "key_locations values"));
                    }
                    List<String> inventory = null;
                    value = args.get("inventory_highlights");
                    if (value != null && !value.isJsonNull()) {
                        if (!value.isJsonArray()) throw new IllegalArgumentException("inventory_highlights must be a string array");
                        inventory = new ArrayList<>();
                        for (JsonElement item : value.getAsJsonArray()) inventory.add(string(item, "inventory_highlights items"));
                    }
                    progress.update(text(args, "goal"), text(args, "phase"), locations, inventory, text(args, "next_step"));
                }
                default -> throw new IllegalArgumentException("command is read, update or clear");
            }
            String xml = progress.formatXml();
            call.complete(ToolOutcome.success(xml.isEmpty() ? "(you have no progress checkpoint)" : xml));
        } catch (IllegalArgumentException bad) {
            call.complete(ToolOutcome.failure(bad.getMessage()));
        }
    }

    private static String text(JsonObject args, String key) {
        JsonElement value = args.get(key);
        return value == null || value.isJsonNull() ? null : string(value, key);
    }
    private static String string(JsonElement value, String name) {
        if (!(value instanceof com.google.gson.JsonPrimitive p) || !p.isString())
            throw new IllegalArgumentException(name + " must be strings");
        return p.getAsString();
    }
}
