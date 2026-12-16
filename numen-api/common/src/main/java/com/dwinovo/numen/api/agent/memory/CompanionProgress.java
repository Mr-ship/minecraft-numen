package com.dwinovo.numen.api.agent.memory;

import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.store.JsonDoc;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 同伴的任务检查点,独立于可压缩的对话历史,存在她自己的家里。 */
public final class CompanionProgress {
    public record Snapshot(String goal, String phase, Map<String, String> keyLocations,
                           List<String> inventoryHighlights, String nextStep, long updatedAtMs) {
        public Snapshot {
            goal = clean(goal);
            phase = clean(phase);
            Map<String, String> locations = new LinkedHashMap<>();
            if (keyLocations != null) keyLocations.forEach((key, value) -> {
                if (!clean(key).isEmpty() && !clean(value).isEmpty()) locations.put(clean(key), clean(value));
            });
            keyLocations = Collections.unmodifiableMap(locations);
            List<String> inventory = new ArrayList<>();
            if (inventoryHighlights != null) inventoryHighlights.forEach(value -> {
                if (!clean(value).isEmpty()) inventory.add(clean(value));
            });
            inventoryHighlights = List.copyOf(inventory);
            nextStep = clean(nextStep);
        }
    }

    private final JsonDoc doc;
    private Snapshot current;
    private int revision;

    public CompanionProgress(Home home) {
        doc = new JsonDoc(home.file("progress.json"), JsonDoc.Format.of(1), home.io());
        JsonObject json = doc.read().orElseGet(JsonObject::new);
        Map<String, String> locations = new LinkedHashMap<>();
        if (json.get("keyLocations") instanceof JsonObject object) object.entrySet().forEach(entry -> {
            String value = string(entry.getValue());
            if (value != null) locations.put(entry.getKey(), value);
        });
        List<String> inventory = new ArrayList<>();
        if (json.get("inventoryHighlights") instanceof JsonArray array) array.forEach(value -> {
            String text = string(value);
            if (text != null) inventory.add(text);
        });
        long updated = json.get("updatedAtMs") instanceof com.google.gson.JsonPrimitive p && p.isNumber()
                ? p.getAsLong() : 0;
        current = new Snapshot(string(json.get("goal")), string(json.get("phase")), locations, inventory,
                string(json.get("nextStep")), updated);
    }

    public synchronized Snapshot snapshot() { return current; }
    public synchronized int revision() { return revision; }
    public synchronized boolean isEmpty() {
        return current.goal().isEmpty() && current.phase().isEmpty() && current.keyLocations().isEmpty()
                && current.inventoryHighlights().isEmpty() && current.nextStep().isEmpty();
    }

    public synchronized Snapshot update(String goal, String phase, Map<String, String> keyLocations,
                                        List<String> inventoryHighlights, String nextStep) {
        current = new Snapshot(goal == null ? current.goal() : goal, phase == null ? current.phase() : phase,
                keyLocations == null ? current.keyLocations() : keyLocations,
                inventoryHighlights == null ? current.inventoryHighlights() : inventoryHighlights,
                nextStep == null ? current.nextStep() : nextStep, System.currentTimeMillis());
        JsonObject json = new JsonObject();
        json.addProperty("goal", current.goal());
        json.addProperty("phase", current.phase());
        JsonObject locations = new JsonObject();
        current.keyLocations().forEach(locations::addProperty);
        json.add("keyLocations", locations);
        JsonArray inventory = new JsonArray();
        current.inventoryHighlights().forEach(inventory::add);
        json.add("inventoryHighlights", inventory);
        json.addProperty("nextStep", current.nextStep());
        json.addProperty("updatedAtMs", current.updatedAtMs());
        doc.write(json);
        revision++;
        return current;
    }

    public synchronized void clear() {
        current = new Snapshot("", "", Map.of(), List.of(), "", 0);
        doc.delete();
        revision++;
    }

    public synchronized String formatXml() { return render(Integer.MAX_VALUE); }

    /** 每栏限制转义后的长度;只在完整码点之间截断,标签与实体始终完整。 */
    public synchronized String formatCompactXml() { return render(84); }

    private String render(int budget) {
        if (isEmpty()) return "";
        return "<progress>" + tag("goal", current.goal(), budget) + tag("phase", current.phase(), budget)
                + tag("key_locations", current.keyLocations().entrySet().stream()
                        .map(e -> e.getKey() + "=" + e.getValue()).collect(java.util.stream.Collectors.joining("; ")), budget)
                + tag("inventory_highlights", String.join("; ", current.inventoryHighlights()), budget)
                + tag("next_step", current.nextStep(), budget) + "</progress>";
    }

    private static String tag(String name, String value, int budget) {
        StringBuilder escaped = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int cp = value.codePointAt(offset);
            offset += Character.charCount(cp);
            String part = switch (cp) {
                case '&' -> "&amp;";
                case '<' -> "&lt;";
                case '>' -> "&gt;";
                case '"' -> "&quot;";
                case '\'' -> "&apos;";
                default -> cp == 9 || cp == 10 || cp == 13 || cp >= 32 && cp <= 0xD7FF
                        || cp >= 0xE000 && cp <= 0xFFFD || cp >= 0x10000 && cp <= 0x10FFFF
                        ? new String(Character.toChars(cp)) : "";
            };
            if (escaped.length() + part.length() > budget) break;
            escaped.append(part);
        }
        return "<" + name + ">" + escaped + "</" + name + ">";
    }

    private static String clean(String value) { return value == null ? "" : value.strip(); }
    private static String string(JsonElement value) {
        return value instanceof com.google.gson.JsonPrimitive p && p.isString() ? p.getAsString() : null;
    }
}
