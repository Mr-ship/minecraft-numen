package com.dwinovo.numen.api.talk;

import org.junit.jupiter.api.Test;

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
}
