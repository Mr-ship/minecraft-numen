package com.dwinovo.numen.api.agent.tool;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikiSearchToolTest {

    private static JsonObject invoke(String argsJson) {
        AtomicReference<String> out = new AtomicReference<>();
        new WikiSearchTool().invoke(new ToolCall("w1", WikiSearchTool.NAME, argsJson, null, out::set));
        return JsonParser.parseString(out.get()).getAsJsonObject();
    }

    @Test
    void listSearchTopicAndErrorValidationWork() {
        JsonObject list = invoke("{\"command\":\"list\"}");
        assertTrue(list.get("success").getAsBoolean(), list.toString());
        assertTrue(list.get("message").getAsString().contains("11_mining_tools"));

        JsonObject search = invoke("{\"command\":\"search\",\"query\":\"铁镐 耐久\",\"max_chars\":1200}");
        assertTrue(search.get("success").getAsBoolean(), search.toString());
        assertTrue(search.get("message").getAsString().contains("250"), search.toString());
        assertTrue(search.get("message").getAsString().length() <= 1200);

        JsonObject topic = invoke("{\"command\":\"topic\",\"topic\":\"17_nether_end\",\"max_chars\":1500}");
        assertTrue(topic.get("success").getAsBoolean(), topic.toString());
        assertTrue(topic.get("message").getAsString().contains("下界"), topic.toString());

        assertFalse(invoke("{\"command\":\"search\"}").get("success").getAsBoolean());
        assertFalse(invoke("{\"command\":\"bad\"}").get("success").getAsBoolean());
        assertFalse(invoke("{\"command\":\"topic\",\"topic\":\"nope\"}").get("success").getAsBoolean());
    }
}
