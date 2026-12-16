package com.dwinovo.numen.api.client.hud;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 头顶气泡契约：仅展示同伴真正说出口的话（或待主人点头审批），绝不再显示"正在执行xxx/正在思考"状态牌。
 */
class SpeechBubblesTest {

    @AfterEach
    void tearDown() {
        SpeechBubbles.clear();
    }

    @Test
    void hidesTaskActivityAndThinkingStatusOverHead() {
        UUID id = UUID.randomUUID();
        assertNull(SpeechBubbles.view(id), "没说话时头顶应完全干净");

        SpeechBubbles.say(id, "家当齐了，直接下矿？");
        SpeechBubbles.View view = SpeechBubbles.view(id);
        assertNotNull(view);
        assertEquals("家当齐了，直接下矿？", view.text());
        assertNull(view.activity(), "头顶不显示正在执行的任务名");
        assertFalse(view.waiting(), "头顶不显示正在思考状态");
        assertFalse(view.hasStatus(), "无审批时不应出现状态行");

        SpeechBubbles.clear(id);
        assertNull(SpeechBubbles.view(id));
    }
}
