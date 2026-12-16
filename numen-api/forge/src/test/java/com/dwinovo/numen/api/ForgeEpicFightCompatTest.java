package com.dwinovo.numen.api;

import com.dwinovo.numen.api.ForgeEpicFightCompat.LocalInput;
import com.dwinovo.numen.api.ForgeEpicFightCompat.MotionState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForgeEpicFightCompatTest {

    @Test
    void usesDirectKeyInputsWhenPresent() {
        LocalInput forward = ForgeEpicFightCompat.computeInput(1.0f, 0.0f, 0.0, 0.0, 0.0f, true, false);
        assertEquals(1.0f, forward.forward(), 1.0e-5f);
        assertEquals(0.0f, forward.strafe(), 1.0e-5f);
        assertTrue(forward.isMoving());

        LocalInput backLeft = ForgeEpicFightCompat.computeInput(-0.3f, 0.3f, 0.0, 0.0, 90.0f, true, false);
        assertEquals(-0.3f, backLeft.forward(), 1.0e-5f);
        assertEquals(0.3f, backLeft.strafe(), 1.0e-5f);
        assertTrue(backLeft.isMoving());
    }

    @Test
    void projectsWorldDisplacementIntoLocalAxesAcrossAllCardinals() {
        // yRot = 0 朝南 (+Z)：向南移动 -> forward=+1，向东 (+X) 移动 -> 左移 strafe=+1
        LocalInput southForward = ForgeEpicFightCompat.computeInput(0.0f, 0.0f, 0.0, 0.2, 0.0f, true, false);
        assertEquals(1.0f, southForward.forward(), 1.0e-4f);
        assertEquals(0.0f, southForward.strafe(), 1.0e-4f);

        LocalInput southBackward = ForgeEpicFightCompat.computeInput(0.0f, 0.0f, 0.0, -0.2, 0.0f, true, false);
        assertEquals(-1.0f, southBackward.forward(), 1.0e-4f);
        assertEquals(0.0f, southBackward.strafe(), 1.0e-4f);

        LocalInput southLeft = ForgeEpicFightCompat.computeInput(0.0f, 0.0f, 0.2, 0.0, 0.0f, true, false);
        assertEquals(0.0f, southLeft.forward(), 1.0e-4f);
        assertEquals(1.0f, southLeft.strafe(), 1.0e-4f);

        // yRot = 90 朝西 (-X)：向西 (-X) 移动 -> forward=+1，向南 (+Z) 移动 -> 左移 strafe=+1
        LocalInput westForward = ForgeEpicFightCompat.computeInput(0.0f, 0.0f, -0.2, 0.0, 90.0f, true, false);
        assertEquals(1.0f, westForward.forward(), 1.0e-4f);
        assertEquals(0.0f, westForward.strafe(), 1.0e-4f);

        LocalInput westLeft = ForgeEpicFightCompat.computeInput(0.0f, 0.0f, 0.0, 0.2, 90.0f, true, false);
        assertEquals(0.0f, westLeft.forward(), 1.0e-4f);
        assertEquals(1.0f, westLeft.strafe(), 1.0e-4f);
    }

    @Test
    void returnsZeroWhenIdleDeadOrRiding() {
        assertEquals(LocalInput.ZERO,
                ForgeEpicFightCompat.computeInput(0.005f, 0.0f, 0.005, 0.005, 0.0f, true, false));
        assertEquals(LocalInput.ZERO,
                ForgeEpicFightCompat.computeInput(1.0f, 0.0f, 0.2, 0.2, 0.0f, false, false));
        assertEquals(LocalInput.ZERO,
                ForgeEpicFightCompat.computeInput(1.0f, 0.0f, 0.2, 0.2, 0.0f, true, true));
    }

    @Test
    void throttlesIdleAndResendsOnChangeOrMovingKeepalive() {
        MotionState state = new MotionState();
        LocalInput walk = new LocalInput(1.0f, 0.0f);

        // 首次必发
        assertTrue(ForgeEpicFightCompat.shouldSend(state, LocalInput.ZERO));
        ForgeEpicFightCompat.recordSent(state, LocalInput.ZERO);

        // 持续静止不发
        state.ticksSinceSync = 50;
        assertFalse(ForgeEpicFightCompat.shouldSend(state, LocalInput.ZERO));

        // 开始移动立即发
        assertTrue(ForgeEpicFightCompat.shouldSend(state, walk));
        ForgeEpicFightCompat.recordSent(state, walk);

        // 移动中未到保活周期不重发
        state.ticksSinceSync = 9;
        assertFalse(ForgeEpicFightCompat.shouldSend(state, walk));

        // 达到保活周期补发
        state.ticksSinceSync = 10;
        assertTrue(ForgeEpicFightCompat.shouldSend(state, walk));
        ForgeEpicFightCompat.recordSent(state, walk);

        // 停步归零立即发，防止客户端卡在原地踏步
        state.ticksSinceSync = 1;
        assertTrue(ForgeEpicFightCompat.shouldSend(state, LocalInput.ZERO));
    }
}
