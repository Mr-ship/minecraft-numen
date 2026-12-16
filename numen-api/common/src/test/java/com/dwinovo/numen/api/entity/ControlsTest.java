package com.dwinovo.numen.api.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ControlsTest {

    @Test
    void stopReleasesMovementAndSprintButKeepsSneakHeld() {
        Controls c = new Controls();
        c.press(Controls.Key.FORWARD);
        c.press(Controls.Key.SPRINT);
        c.press(Controls.Key.SNEAK);
        c.press(Controls.Key.JUMP);

        c.stop();
        assertFalse(c.held(Controls.Key.FORWARD));
        assertFalse(c.held(Controls.Key.SPRINT));
        assertFalse(c.held(Controls.Key.JUMP));
        assertTrue(c.held(Controls.Key.SNEAK), "stop 保留潜行键防止边沿站起");

        c.releaseAll();
        assertFalse(c.held(Controls.Key.SNEAK));
    }

    @Test
    void setKeyTogglesPressedStateDeterministically() {
        Controls c = new Controls();
        c.set(Controls.Key.SPRINT, true);
        assertTrue(c.held(Controls.Key.SPRINT));
        c.set(Controls.Key.SPRINT, false);
        assertFalse(c.held(Controls.Key.SPRINT));
    }
}
