package com.dwinovo.numen.api.mind;

import com.dwinovo.numen.api.agent.inbox.EventQueue;
import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.library.EntryId;
import com.dwinovo.numen.api.store.Io;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientPrefsTest {

    @TempDir
    Path dir;

    private Home home(String name) {
        return new Home(dir.resolve(name), Io.direct(e -> {
            throw e;
        }));
    }

    @Test
    void defaultsToMaxInitiativeLevelTen() {
        ClientPrefs prefs = new ClientPrefs(home("fresh"));
        assertEquals(10, prefs.initiative());
        assertEquals(EventQueue.DEFAULT_LEVEL, prefs.initiative());
    }

    @Test
    void upgradesV1PrefsByFlippingInvertedInitiativeScale() throws Exception {
        Path root = dir.resolve("v1_fastest");
        Files.createDirectories(root);
        Files.writeString(root.resolve("prefs.json"), """
                {
                  "v": 1,
                  "initiative": 1,
                  "disabled": {
                    "skill": ["minecraft:foo"]
                  }
                }
                """);

        ClientPrefs prefs = new ClientPrefs(home("v1_fastest"));
        assertEquals(10, prefs.initiative(), "旧版 1 档(最快)升级为新版 10 档(拉满)");
        assertFalse(prefs.enabled("skill", EntryId.parse("minecraft:foo")), "禁用条目迁移不丢失");

        // 写出后应以 v=2 落盘，再读不再二次翻转
        prefs.setInitiative(9);
        String saved = Files.readString(root.resolve("prefs.json"));
        assertTrue(saved.contains("\"v\": 2"));
        assertEquals(9, new ClientPrefs(home("v1_fastest")).initiative());
    }

    @Test
    void upgradesV1DefaultThreeToEightAndKeepsV2Verbatim() throws Exception {
        Path v1 = dir.resolve("v1_default");
        Files.createDirectories(v1);
        Files.writeString(v1.resolve("prefs.json"), "{\"v\": 1, \"initiative\": 3}");
        assertEquals(8, new ClientPrefs(home("v1_default")).initiative());

        Path v2 = dir.resolve("v2_keep");
        Files.createDirectories(v2);
        Files.writeString(v2.resolve("prefs.json"), "{\"v\": 2, \"initiative\": 2}");
        assertEquals(2, new ClientPrefs(home("v2_keep")).initiative());
    }
}
