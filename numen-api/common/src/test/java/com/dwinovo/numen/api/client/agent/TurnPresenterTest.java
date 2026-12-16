package com.dwinovo.numen.api.client.agent;

import com.dwinovo.numen.api.agent.loop.LoopStatus;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** 说话人显示名:自定义同伴名优先,缺失/空白退回人设名,都没有用 UUID 兜底。 */
class TurnPresenterTest {

    private static final UUID HER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Supplier<LoopStatus> NO_STATUS = () -> null;
    private static final Consumer<Boolean> NO_SPEAKING = playing -> { };

    private static TurnPresenter presenter(Supplier<String> companionName, Supplier<String> personaName) {
        return new TurnPresenter(HER, NO_STATUS, companionName, personaName, NO_SPEAKING);
    }

    @Test
    void customNameWinsOverPersonaAndIsStripped() {
        assertEquals("GPT", presenter(() -> "GPT", () -> "老墨").speakerName());
        assertEquals("GPT", presenter(() -> "  GPT  ", () -> "老墨").speakerName(), "两端空白应被去掉");
    }

    @Test
    void blankOrNullCustomNameFallsBackToPersona() {
        assertEquals("老墨", presenter(() -> null, () -> "老墨").speakerName());
        assertEquals("老墨", presenter(() -> "", () -> "老墨").speakerName());
        assertEquals("老墨", presenter(() -> "   ", () -> "老墨").speakerName());
        assertEquals("老墨", presenter(() -> null, () -> "  老墨  ").speakerName(), "人设名也去空白");
    }

    @Test
    void bothAbsentFallsBackToUuidNeverNullLiteral() {
        assertEquals(HER.toString(), presenter(() -> null, () -> null).speakerName());
        assertEquals(HER.toString(), presenter(() -> "  ", () -> "").speakerName());
        assertNotEquals("null", presenter(() -> null, () -> null).speakerName(), "绝不返回字面量 null");
    }

    @Test
    void speakerNameReflectsCustomNameUpdatesImmediately() {
        String[] custom = { "CCC" };
        TurnPresenter p = presenter(() -> custom[0], () -> "阿光");
        assertEquals("CCC", p.speakerName());
        custom[0] = "GLM2";
        assertEquals("GLM2", p.speakerName(), "自定义名改了,下次取值立刻跟上");
    }
}
