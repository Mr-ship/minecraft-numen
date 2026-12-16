package com.dwinovo.numen.plugins.minecraft.task.move;

import com.dwinovo.numen.api.sdk.ApiTester;
import com.dwinovo.numen.plugins.minecraft.NumenApiFixture;
import com.dwinovo.numen.plugins.minecraft.nav.Walking;
import com.dwinovo.numen.plugins.minecraft.pathing.spec.RouteSpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("mc")
class MovePaceAndApiTest {

    @BeforeAll
    static void boot() {
        NumenApiFixture.install();
    }

    @Test
    void walkingSpecPropagatesAllPaces() {
        assertEquals(RouteSpec.Pace.AUTO, Walking.spec().pace());
        assertEquals(RouteSpec.Pace.SPRINT, Walking.spec(RouteSpec.Pace.SPRINT).pace());
        assertEquals(RouteSpec.Pace.SNEAK, Walking.spec(RouteSpec.Pace.SNEAK).pace());
        assertEquals(RouteSpec.Pace.AUTO, Walking.spec(null).pace());
    }

    @Test
    void moveApiWithSprintSneakAndCrouchPassesApiTesterLint() {
        List<ApiTester.Lint> lints = ApiTester.lint().stream()
                .filter(l -> l.where().equals("minecraft.move.sprint")
                        || l.where().equals("minecraft.move.sneak")
                        || l.where().equals("minecraft.move.crouch"))
                .toList();
        assertTrue(lints.isEmpty(), "MoveApi new verbs lint issues: " + lints);
    }
}
