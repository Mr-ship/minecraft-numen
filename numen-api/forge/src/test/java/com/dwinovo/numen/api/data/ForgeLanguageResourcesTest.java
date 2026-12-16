package com.dwinovo.numen.api.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ForgeLanguageResourcesTest {
    @Test
    void bothGeneratedLocalesReachTheForgeClasspath() throws IOException {
        JsonObject english = language("en_us");
        JsonObject chinese = language("zh_cn");
        assertEquals(english.keySet(), chinese.keySet());
        for (String key : List.of(ModLanguageData.Keys.KEY_CATEGORY_NUMEN, ModLanguageData.Keys.KEY_OPEN_ROSTER,
                ModLanguageData.Keys.KEY_COMPANION_WHEEL, ModLanguageData.Keys.KEY_TALK_COMPANION,
                ModLanguageData.Keys.KEY_QUICK_VOICE, ModLanguageData.Keys.PROVIDER_FORM_API_KEY,
                "numen.brain.external_companions", "numen.brain.external_companions_hint")) {
            assertNotNull(chinese.get(key), key);
            assertFalse(chinese.get(key).getAsString().isBlank(), key);
            assertFalse(english.get(key).getAsString().isBlank(), key);
        }
    }

    private JsonObject language(String locale) throws IOException {
        String path = "/assets/numen/lang/" + locale + ".json";
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertNotNull(in, path + " missing; run :numen-api:forge:Data before building");
            JsonObject actual = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject expected = new JsonObject();
            ModLanguageData.addTranslations(locale, expected::addProperty);
            assertEquals(expected, actual, "Regenerate stale translations with :numen-api:forge:Data");
            return actual;
        }
    }
}
