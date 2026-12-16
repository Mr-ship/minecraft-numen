package com.dwinovo.numen.api.mind;

import com.dwinovo.numen.api.agent.llm.ModelCatalog;
import com.dwinovo.numen.api.agent.llm.ProviderLibrary;
import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.keys.Keychain;
import com.dwinovo.numen.api.keys.Keys;
import com.dwinovo.numen.api.library.Library;
import com.dwinovo.numen.api.library.LibraryHub;
import com.dwinovo.numen.api.library.LibraryKind;
import com.dwinovo.numen.api.library.Shipped;
import com.dwinovo.numen.api.library.Switches;
import com.dwinovo.numen.api.mcp.server.McpMode;
import com.dwinovo.numen.api.store.Io;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证模型档案在 LibraryDesk 与 ProviderForm 中按单条档案独立存储、读取、检测与删除 API Key，
 * 同时保持未单独设置时的服务商公共 key 向后兼容。
 */
class ProviderPerProfileKeyTest {

    private static final UUID OWNER = UUID.randomUUID();

    @TempDir
    Path dir;

    private LibraryHub hub;
    private Keychain keychain;
    private ProviderLibrary providers;
    private ModelCatalog catalog;
    private LibraryDesk desk;

    @BeforeEach
    void setup() {
        Io io = Io.direct(e -> {
            throw e;
        });
        hub = LibraryHub.local(new Home(dir.resolve("library"), io), Switches.inMemory(), List.of(), java.util.Set.of());
        keychain = new Keychain(new Home(dir.resolve("client"), io));
        catalog = new ModelCatalog(() -> "");
        providers = new ProviderLibrary(hub.library(ProviderLibrary.KIND), new Keys(keychain), catalog);
        desk = new LibraryDesk(new LibraryDesk.Sources() {
            @Override public Library library(LibraryKind kind) { return hub.library(kind); }
            @Override public ProviderLibrary providers() { return providers; }
            @Override public ClientPrefs prefs() { return null; }
            @Override public List<LoopHost> brains() { return List.of(); }
            @Override public Shipped.Manifest manifest() { return hub.manifest(); }
            @Override public Keychain keys() { return keychain; }
            @Override public ClientMcp mcp() { return null; }
            @Override public McpMode external() { return null; }
        }, catalog);
    }

    @Test
    void createAndEditTwoCustomProfilesWithSeparateApiKeys() throws Exception {
        JsonObject putGpt = new JsonObject();
        putGpt.addProperty("name", "gpt");
        putGpt.addProperty("provider", "custom");
        putGpt.addProperty("protocol", "chat");
        putGpt.addProperty("model", "gpt-6.2-sol");
        putGpt.addProperty("base_url", "https://catbee.online/v1");
        putGpt.addProperty("apiKey", "sk-gpt-only");

        LibraryDesk.Result r1 = desk.handle(OWNER, LibraryDesk.PROVIDER, LibraryDesk.PUT, putGpt);
        assertNull(r1.problem());
        JsonObject gptRow = findRow(r1.entries(), "my:gpt");
        assertTrue(gptRow.get("keySet").getAsBoolean(), "新建带 apiKey 后立即标记 keySet=true");
        assertTrue(gptRow.get("hasOwnKey").getAsBoolean());

        JsonObject putQwen = new JsonObject();
        putQwen.addProperty("name", "QWEN");
        putQwen.addProperty("provider", "custom");
        putQwen.addProperty("protocol", "chat");
        putQwen.addProperty("model", "qwen4-35b-a3b");
        putQwen.addProperty("base_url", "https://models.hunnu.edu.cn/v1");
        putQwen.addProperty("apiKey", "sk-qwen-only");

        LibraryDesk.Result r2 = desk.handle(OWNER, LibraryDesk.PROVIDER, LibraryDesk.PUT, putQwen);
        assertNull(r2.problem());

        // 两个同属 custom 的档案拥有各自独立的 key，互不覆盖，且不污染 custom 公共 key
        assertEquals("sk-gpt-only", providers.key("my:gpt"));
        assertEquals("sk-qwen-only", providers.key("my:QWEN"));
        assertNull(keychain.get("custom"));

        // KEY 表中包含两个 profile.* 独立槽位，客户端打开编辑页可准确回显
        String keyTable = desk.view(OWNER, LibraryDesk.KEY);
        assertEquals("sk-gpt-only", findKeyRow(keyTable, ProviderLibrary.keyService("my:gpt")));
        assertEquals("sk-qwen-only", findKeyRow(keyTable, ProviderLibrary.keyService("my:QWEN")));

        // 磁盘上的档案 JSON 不含明文 key
        String onDisk = Files.readString(dir.resolve("library/provider/my/gpt.json"));
        assertFalse(onDisk.contains("sk-gpt-only"));

        // 编辑 my:gpt 不带 apiKey 字段时，保留原有独立 key
        JsonObject editWithoutKey = new JsonObject();
        editWithoutKey.addProperty("id", "my:gpt");
        editWithoutKey.addProperty("name", "gpt");
        editWithoutKey.addProperty("provider", "custom");
        editWithoutKey.addProperty("protocol", "chat");
        editWithoutKey.addProperty("model", "gpt-6.2-sol-v2");
        editWithoutKey.addProperty("base_url", "https://catbee.online/v1");
        assertNull(desk.handle(OWNER, LibraryDesk.PROVIDER, LibraryDesk.PUT, editWithoutKey).problem());
        assertEquals("sk-gpt-only", providers.key("my:gpt"));

        // 删除 my:gpt 同步清理它的独立 key，不影响 my:QWEN
        JsonObject del = new JsonObject();
        del.addProperty("id", "my:gpt");
        assertNull(desk.handle(OWNER, LibraryDesk.PROVIDER, LibraryDesk.DELETE, del).problem());
        assertNull(keychain.get(ProviderLibrary.keyService("my:gpt")));
        assertEquals("sk-qwen-only", providers.key("my:QWEN"));
    }

    @Test
    void providerFormCheckResolvesPerProfileKeyByIdAndFallsBackToSharedKey() {
        // 无任何 key 时返回 need_key
        JsonObject draft = new JsonObject();
        draft.addProperty("provider", "custom");
        draft.addProperty("protocol", "chat");
        draft.addProperty("model", "gpt-6.2-sol");
        // 刻意不给 base_url：若找到了 key 就会走到 need_url；找不到 key 会停在 need_key
        JsonObject body = new JsonObject();
        body.addProperty("id", "my:gpt");
        body.add("draft", draft);

        JsonObject resNoKey = ProviderForm.check(catalog, providers.keys(), body).join();
        assertEquals(ProviderForm.STATE_NEED_KEY, resNoKey.get("state").getAsString());

        // 仅给 my:gpt 配置独立 key 后，带 id=my:gpt 能命中 key 并推进到 need_url；而 my:other 仍为 need_key
        keychain.put(ProviderLibrary.keyService("my:gpt"), "sk-gpt-only");
        JsonObject resOwnKey = ProviderForm.check(catalog, providers.keys(), body).join();
        assertEquals(ProviderForm.STATE_NEED_URL, resOwnKey.get("state").getAsString());

        JsonObject otherBody = new JsonObject();
        otherBody.addProperty("id", "my:other");
        otherBody.add("draft", draft);
        JsonObject resOtherNoKey = ProviderForm.check(catalog, providers.keys(), otherBody).join();
        assertEquals(ProviderForm.STATE_NEED_KEY, resOtherNoKey.get("state").getAsString());

        // 存在服务商公共 key 时，my:other 向后兼容回退命中公共 key
        keychain.put("custom", "sk-shared");
        JsonObject resFallback = ProviderForm.check(catalog, providers.keys(), otherBody).join();
        assertEquals(ProviderForm.STATE_NEED_URL, resFallback.get("state").getAsString());
    }

    private static JsonObject findRow(String entriesJson, String id) {
        JsonArray arr = JsonParser.parseString(entriesJson).getAsJsonArray();
        for (JsonElement e : arr) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("id") && id.equals(o.get("id").getAsString())) {
                return o;
            }
        }
        throw new AssertionError("row not found: " + id);
    }

    private static String findKeyRow(String entriesJson, String service) {
        JsonArray arr = JsonParser.parseString(entriesJson).getAsJsonArray();
        for (JsonElement e : arr) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("service") && service.equals(o.get("service").getAsString())) {
                return o.has("mine") ? o.get("mine").getAsString() : null;
            }
        }
        return null;
    }
}
