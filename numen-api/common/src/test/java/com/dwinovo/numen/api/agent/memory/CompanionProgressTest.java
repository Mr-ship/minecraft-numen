package com.dwinovo.numen.api.agent.memory;

import com.dwinovo.numen.api.agent.loop.LoopEvent;
import com.dwinovo.numen.api.agent.request.MemoryPreamble;
import com.dwinovo.numen.api.agent.request.RuntimeState;
import com.dwinovo.numen.api.agent.tool.ProgressTool;
import com.dwinovo.numen.api.agent.tool.ToolAnchor;
import com.dwinovo.numen.api.agent.tool.ToolCall;
import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.sdk.ClientContext;
import com.dwinovo.numen.api.store.Io;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class CompanionProgressTest {
    @TempDir Path dir;

    private Home home() { return new Home(dir, Io.direct(error -> { throw error; })); }

    @Test void persistsAndRestoresPartialUpdates() {
        CompanionProgress progress = new CompanionProgress(home());
        assertTrue(progress.isEmpty());
        assertEquals("", progress.formatXml());
        assertEquals(0, progress.revision());
        progress.update("  armor  ", " mine ", Map.of(" base ", " 1,64,3 "), List.of(" iron x8 "), " smelt ");
        CompanionProgress.Snapshot original = progress.snapshot();
        assertEquals(1, progress.revision());
        assertTrue(Files.exists(dir.resolve("progress.json")));
        assertEquals(original, new CompanionProgress(home()).snapshot());
        progress.update(null, "craft", null, null, "");
        assertEquals(2, progress.revision());
        assertEquals("armor", progress.snapshot().goal());
        assertEquals("mine", original.phase());
        assertEquals(Map.of("base", "1,64,3"), progress.snapshot().keyLocations());
        assertEquals(List.of("iron x8"), progress.snapshot().inventoryHighlights());
        assertEquals("", progress.snapshot().nextStep());
        assertTrue(progress.snapshot().updatedAtMs() > 0);
        assertEquals(progress.snapshot(), new CompanionProgress(home()).snapshot());
    }

    @Test void clearsOnDiskAndCountsEveryMutation() {
        CompanionProgress progress = new CompanionProgress(home());
        progress.update("goal", null, null, null, null);
        progress.clear();
        assertTrue(progress.isEmpty());
        assertEquals(2, progress.revision());
        assertTrue(new CompanionProgress(home()).isEmpty());
        progress.clear();
        assertEquals(3, progress.revision());
        progress.update("", "", Map.of(), List.of(), "");
        assertTrue(progress.isEmpty(), "timestamp alone is not content");
        assertEquals("", progress.formatCompactXml());
    }

    @Test void missingNullAndWrongTypedFieldsDefaultSafely() throws Exception {
        Files.writeString(dir.resolve("progress.json"), """
                {"goal":null,"phase":12,"keyLocations":{"base":" 1,2,3 ","bad":{}},
                 "inventoryHighlights":[null,42," iron "],"updatedAtMs":"bad"}
                """);
        CompanionProgress.Snapshot snapshot = new CompanionProgress(home()).snapshot();
        assertEquals("", snapshot.goal());
        assertEquals("", snapshot.phase());
        assertEquals(Map.of("base", "1,2,3"), snapshot.keyLocations());
        assertEquals(List.of("iron"), snapshot.inventoryHighlights());
        assertEquals("", snapshot.nextStep());
        assertEquals(0, snapshot.updatedAtMs());
        Files.writeString(dir.resolve("progress.json"), "{}");
        assertTrue(new CompanionProgress(home()).isEmpty());
    }

    @Test void snapshotsOwnImmutableCollections() {
        CompanionProgress progress = new CompanionProgress(home());
        Map<String, String> locations = new LinkedHashMap<>(Map.of("base", "1,2,3"));
        List<String> inventory = new ArrayList<>(List.of("iron"));
        var snapshot = progress.update("", "", locations, inventory, "");
        locations.clear();
        inventory.clear();
        assertEquals(1, snapshot.keyLocations().size());
        assertEquals(1, snapshot.inventoryHighlights().size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.keyLocations().put("mine", "0,0,0"));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.inventoryHighlights().add("gold"));
    }

    @Test void xmlEscapesAndCompactOutputStaysValidAndBounded() throws Exception {
        CompanionProgress progress = new CompanionProgress(home());
        String special = "<&>\"'😀";
        progress.update(special.repeat(300), special.repeat(300), Map.of(special, special.repeat(300)),
                List.of(special.repeat(300)), special.repeat(300));
        String xml = progress.formatXml();
        assertTrue(xml.contains("&lt;&amp;&gt;&quot;&apos;😀"));
        assertEquals(special.repeat(300), parse(xml).getElementsByTagName("goal").item(0).getTextContent());
        String compact = progress.formatCompactXml();
        assertTrue(compact.length() <= 600, "length=" + compact.length());
        assertEquals(1, parse(compact).getElementsByTagName("next_step").getLength());
        progress.update("bad\u0001\uD800", null, null, null, null);
        assertEquals("bad", parse(progress.formatXml()).getElementsByTagName("goal").item(0).getTextContent());
    }

    private static org.w3c.dom.Document parse(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static NoteBook notes() {
        return new NoteBook(new NoteBook.Shelf() {
            public void put(NoteBook.Note note) {}
            public void forget(String name) {}
            public void clear() {}
            public CompletableFuture<NoteBook.Note> get(String name) { return CompletableFuture.completedFuture(null); }
        }, () -> 1);
    }

    @Test void preambleReinjectsBothAfterRevisionOrTranscriptBoundary() {
        NoteBook notes = notes();
        CompanionProgress progress = new CompanionProgress(home());
        progress.update("armor", null, null, null, null);
        notes.write("base", "base 1,2,3", "world", "");
        MemoryPreamble preamble = new MemoryPreamble(notes, progress);
        String initial = preamble.next();
        assertTrue(initial.startsWith("<progress>"));
        assertTrue(initial.contains("<memory"));
        assertEquals("", preamble.next());
        for (LoopEvent.Boundary boundary : List.of(LoopEvent.Boundary.COMPACT, LoopEvent.Boundary.CLEAR)) {
            preamble.on(new LoopEvent.TranscriptBoundary(boundary));
            assertEquals(initial, preamble.next());
            assertEquals("", preamble.next());
        }
        progress.update(null, "craft", null, null, null);
        assertTrue(preamble.next().contains("<memory"));
        notes.write("mine", "mine 2,3,4", "world", "");
        assertTrue(preamble.next().contains("<progress>"));
        assertEquals(notes.formatXml(), new MemoryPreamble(notes).next());
    }

    @Test void runtimeReadsTheLatestCompactProgressAndKeepsOldConstructor() throws Exception {
        CompanionProgress progress = new CompanionProgress(home());
        RuntimeState runtime = new RuntimeState(UUID.randomUUID(), () -> null, () -> null, () -> null, () -> 0,
                () -> progress);
        assertFalse(runtime.xml().contains("<progress>"));
        progress.update("armor".repeat(300), null, null, null, "smelt");
        assertTrue(runtime.xml().contains(progress.formatCompactXml()));
        assertEquals("runtime_state", parse(runtime.xml()).getDocumentElement().getTagName());
        progress.update(null, null, null, null, "craft");
        assertTrue(runtime.xml().contains("<next_step>craft</next_step>"));
        assertEquals("<runtime_state>" + progress.formatCompactXml() + "</runtime_state>",
                RuntimeState.withProgress("", progress));
        assertTrue(RuntimeState.withProgress("<runtime_state><you>A</you></runtime_state>", progress)
                .contains("<you>A</you><progress>"));
        assertFalse(new RuntimeState(UUID.randomUUID(), () -> null, () -> null, () -> null, () -> 0).xml()
                .contains("<progress>"));
        progress.clear();
        assertFalse(runtime.xml().contains("<progress>"));
    }

    private static JsonObject call(CompanionProgress progress, String args) {
        ToolAnchor anchor = (ToolAnchor) Proxy.newProxyInstance(ToolAnchor.class.getClassLoader(),
                new Class<?>[]{ToolAnchor.class, ClientContext.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("progress")) return progress;
                    throw new UnsupportedOperationException(method.getName());
                });
        AtomicReference<String> result = new AtomicReference<>();
        new ProgressTool().invoke(new ToolCall("p1", ProgressTool.NAME, args, anchor, result::set));
        return JsonParser.parseString(result.get()).getAsJsonObject();
    }

    @Test void progressToolReadsUpdatesClearsAndRejectsInvalidInput() {
        CompanionProgress progress = new CompanionProgress(home());
        assertTrue(call(progress, "{\"command\":\"read\"}").get("success").getAsBoolean());
        JsonObject wrote = call(progress, """
                {"command":"update","goal":"armor","phase":"mine","key_locations":{"base":"1,2,3"},
                 "inventory_highlights":["iron x8"],"next_step":"smelt"}
                """);
        assertTrue(wrote.get("success").getAsBoolean(), wrote.toString());
        assertEquals("armor", progress.snapshot().goal());
        assertTrue(call(progress, "{\"command\":\"read\"}").get("message").getAsString().contains("base=1,2,3"));
        assertTrue(call(progress, "{\"command\":\"update\",\"phase\":\"craft\"}").get("success").getAsBoolean());
        assertEquals("smelt", progress.snapshot().nextStep());
        for (String args : List.of("{}", "[]", "{\"command\":\"update\",\"inventory_highlights\":[4]}",
                "{\"command\":\"update\",\"key_locations\":[]}")) {
            assertFalse(call(progress, args).get("success").getAsBoolean(), args);
        }
        assertEquals(2, progress.revision(), "invalid updates do not mutate state");
        assertTrue(call(progress, "{\"command\":\"clear\"}").get("success").getAsBoolean());
        assertTrue(progress.isEmpty());
        assertFalse(call(null, "{\"command\":\"read\"}").get("success").getAsBoolean());
    }
}
