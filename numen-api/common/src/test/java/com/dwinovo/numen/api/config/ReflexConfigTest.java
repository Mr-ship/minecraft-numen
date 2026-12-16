package com.dwinovo.numen.api.config;

import com.dwinovo.numen.api.home.Home;
import com.dwinovo.numen.api.store.Io;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReflexConfigTest {

    @TempDir
    Path dir;

    @AfterEach
    void tearDown() {
        ReflexConfig.overrideForTest(null);
    }

    @Test
    void writesConservativeDefaultsAndReloadsCustomThresholds() throws Exception {
        Home server = new Home(dir.resolve("server"), Io.direct(e -> {
            throw e;
        }));
        ReflexConfig config = new ReflexConfig(server);

        ReflexConfig.Snapshot d = config.snapshot();
        assertEquals(0.50, d.lowHealthRatio(), 1e-6);
        assertEquals(0.35, d.criticalHealthRatio(), 1e-6);
        assertEquals(5, d.toolDurabilityThreshold());
        assertEquals(200, d.maxReflexHoldTicks());
        assertTrue(d.enableFireLavaEscape());
        assertTrue(d.enableVitalSurvival());
        assertTrue(d.enableToolDurabilityGuard());
        assertEquals(6, d.autoEatHungerThreshold());
        assertTrue(d.enableMiningTierGuard());
        assertTrue(d.enableAmbientPresence());
        assertEquals(2400, d.idleAutonomyTicks());
        assertTrue(Files.exists(dir.resolve("server/reflex.json")));

        Files.writeString(dir.resolve("server/reflex.json"), """
                {
                  "v": 1,
                  "lowHealthRatio": 0.6,
                  "criticalHealthRatio": 0.25,
                  "lowHealthHostileRadius": 20.0,
                  "toolDurabilityThreshold": 12,
                  "maxReflexHoldTicks": 160,
                  "reflexCooldownTicks": 40,
                  "enableFireLavaEscape": true,
                  "enableVitalSurvival": true,
                  "enableToolDurabilityGuard": true,
                  "enableShieldBlock": false,
                  "enableEmergencyWall": true
                }
                """);
        config.reload();
        ReflexConfig.Snapshot updated = config.snapshot();
        assertEquals(0.6, updated.lowHealthRatio(), 1e-6);
        assertEquals(0.25, updated.criticalHealthRatio(), 1e-6);
        assertEquals(20.0, updated.lowHealthHostileRadius(), 1e-6);
        assertEquals(12, updated.toolDurabilityThreshold());
        assertEquals(160, updated.maxReflexHoldTicks());
        assertEquals(40, updated.reflexCooldownTicks());
        assertFalse(updated.enableShieldBlock());
    }

    @Test
    void brokenFileFallsBackToDefaultsAndOutOfRangeValuesAreClamped() throws Exception {
        Home server = new Home(dir.resolve("broken"), Io.direct(e -> {
            throw e;
        }));
        Files.createDirectories(dir.resolve("broken"));
        Files.writeString(dir.resolve("broken/reflex.json"), "{broken json");
        ReflexConfig config = new ReflexConfig(server);
        assertEquals(ReflexConfig.Snapshot.DEFAULTS, config.snapshot());

        ReflexConfig.Snapshot clamped = new ReflexConfig.Snapshot(
                2.0, 1.5, 100.0, -5, 1, -10, true, true, true, true, true);
        assertEquals(0.95, clamped.lowHealthRatio(), 1e-6);
        assertEquals(0.95, clamped.criticalHealthRatio(), 1e-6);
        assertEquals(48.0, clamped.lowHealthHostileRadius(), 1e-6);
        assertEquals(1, clamped.toolDurabilityThreshold());
        assertEquals(20, clamped.maxReflexHoldTicks());
        assertEquals(0, clamped.reflexCooldownTicks());
    }
}
