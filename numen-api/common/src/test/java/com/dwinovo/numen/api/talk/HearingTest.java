package com.dwinovo.numen.api.talk;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HearingTest {

    @Test
    void mentionsCompanionMatchesChineseAndAsciiWordBoundariesAccurately() {
        assertTrue(Hearing.mentionsCompanion("老墨，能分我两块烤牛排吗？", "老墨"));
        assertTrue(Hearing.mentionsCompanion("@老墨 后面有苦力怕！", "老墨"));
        assertTrue(Hearing.mentionsCompanion("快看团子在干嘛", "团子"));
        assertFalse(Hearing.mentionsCompanion("大家晚上先回屋睡觉吧", "老墨"));

        assertTrue(Hearing.mentionsCompanion("muse come here", "muse"));
        assertTrue(Hearing.mentionsCompanion("@Muse, watch out!", "muse"));
        assertTrue(Hearing.mentionsCompanion("hey MUSE!", "muse"));
        assertFalse(Hearing.mentionsCompanion("this amusement park is huge", "muse"),
                "英文名需按词边界匹配，避免子串误触发");
        assertFalse(Hearing.mentionsCompanion("", "muse"));
        assertFalse(Hearing.mentionsCompanion("hello", ""));
    }

    @Test
    void deduplicatesRapidMultiChannelDeliveryWithoutBlockingLaterMessages() {
        Hearing.clearDedupForTest();
        UUID companion = UUID.randomUUID();
        String sender = UUID.randomUUID().toString();
        assertTrue(Hearing.markNotDuplicate("public", companion, sender, "muse 来一下", 1_000L));
        assertFalse(Hearing.markNotDuplicate("public", companion, sender, "muse 来一下", 1_200L),
                "ServerChatEvent 与 FakeClient 在去重窗口内双到达时应只放行一次");
        assertTrue(Hearing.markNotDuplicate("public", companion, sender, "muse 换一句话", 1_200L),
                "不同内容不拦截");
        assertTrue(Hearing.markNotDuplicate("public", companion, sender, "muse 来一下", 3_000L),
                "超过去重窗口后相同提醒可再次触发");
        assertTrue(Hearing.markNotDuplicate("whisper", companion, sender, "muse 来一下", 1_200L),
                "不同通道类型互相独立");
        Hearing.clearDedupForTest();
    }
}
