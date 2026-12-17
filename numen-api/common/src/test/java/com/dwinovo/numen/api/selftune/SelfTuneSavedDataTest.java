package com.dwinovo.numen.api.selftune;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SelfTuneSavedDataTest {

    @Test
    void addsDeduplicatesRemovesAndPersistsGlobalAndPersonalRulesAcrossNbt() {
        SelfTuneSavedData store = new SelfTuneSavedData();
        UUID compA = UUID.randomUUID();
        UUID compB = UUID.randomUUID();

        assertEquals("刚进世界就立刻自己找事干", store.addRule(compA, true, "  刚进世界就立刻自己找事干  "));
        assertEquals("刚进世界就立刻自己找事干", store.addRule(compA, true, "刚进世界就立刻自己找事干"));
        assertEquals(1, store.globalRules().size(), "duplicate global rule should overwrite instead of duplicating");

        store.addRule(compA, false, "做完一件事不要反问下一步");
        store.addRule(compB, false, "晚上优先探洞");
        assertEquals(3, store.setIdleIntervalSeconds(3));
        assertEquals(2, store.setIdleIntervalSeconds(1), "interval clamps to minimum 2 seconds");
        assertEquals(120, store.setIdleIntervalSeconds(999), "interval clamps to maximum 120 seconds");
        assertEquals(4, store.setIdleIntervalSeconds(4));

        CompoundTag saved = store.save(new CompoundTag());
        SelfTuneSavedData loaded = SelfTuneSavedData.load(saved);
        assertEquals(4, loaded.idleIntervalSeconds());
        assertEquals(List.of("刚进世界就立刻自己找事干"), loaded.globalRules());
        assertEquals(List.of("做完一件事不要反问下一步"), loaded.companionRules(compA));
        assertEquals(List.of("晚上优先探洞"), loaded.companionRules(compB));

        assertEquals("做完一件事不要反问下一步", loaded.removeRule(compA, false, "1"));
        assertTrue(loaded.companionRules(compA).isEmpty());
        assertNull(loaded.removeRule(compA, false, "not-found"));

        loaded.forgetCompanion(compB);
        assertTrue(loaded.companionRules(compB).isEmpty());
        assertEquals(1, loaded.globalRules().size(), "forgetting one companion never drops global rules");
    }
}
