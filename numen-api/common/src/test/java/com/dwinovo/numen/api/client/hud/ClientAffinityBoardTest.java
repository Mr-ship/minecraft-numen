package com.dwinovo.numen.api.client.hud;

import com.dwinovo.numen.api.network.payload.AffinityBoardPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientAffinityBoardTest {

    @AfterEach
    void tearDown() {
        ClientAffinityBoard.clear();
        ClientAffinityBoard.setVisible(true);
    }

    @Test
    void updatesEntriesTracksTransientFlashAndTogglesVisibility() {
        UUID her = UUID.randomUUID();
        AffinityBoardPayload.Entry entry = new AffinityBoardPayload.Entry(
                her, "阿光", 86, "soulmate", "生死之交", "开心", "给我两块烤牛排", 1, true, 6, "送了烤牛排");

        ClientAffinityBoard.update(new AffinityBoardPayload(List.of(entry)));

        assertEquals(1, ClientAffinityBoard.entries().size());
        assertEquals("阿光", ClientAffinityBoard.entries().get(0).companionName());
        assertEquals(86, ClientAffinityBoard.entries().get(0).score());

        long now = System.currentTimeMillis();
        ClientAffinityBoard.Flash flash = ClientAffinityBoard.activeFlash(her, now);
        assertNotNull(flash);
        assertEquals(6, flash.delta());
        assertNull(ClientAffinityBoard.activeFlash(her, now + ClientAffinityBoard.FLASH_DURATION_MS + 100));

        assertTrue(ClientAffinityBoard.visible());
        assertFalse(ClientAffinityBoard.toggleVisible());
        assertTrue(ClientAffinityBoard.toggleVisible());

        assertEquals(0xFFFF6FAE, AffinityBoardHud.tierColor("soulmate", 100));
        assertEquals(0xFF4CD97B, AffinityBoardHud.tierColor("close_friend", 70));
        assertEquals(0xFFFF4757, AffinityBoardHud.tierColor("hostile", -60));

        ClientAffinityBoard.clear();
        assertTrue(ClientAffinityBoard.entries().isEmpty());
    }
}
