package com.cinemamod.mcef.internal;

import com.cinemamod.mcef.MCEFLifecycle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFBootstrapTest {
    @AfterEach
    void resetScreenState() {
        MCEFBootstrap.resetScreenStateForTests();
    }

    @Test
    void tickActionsFollowLifecycleState() {
        assertEquals(MCEFBootstrap.TickAction.INITIALIZE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.READY));
        assertEquals(MCEFBootstrap.TickAction.LEAVE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.INITIALIZED));
        assertEquals(MCEFBootstrap.TickAction.LEAVE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.SHUTTING_DOWN));
        assertEquals(MCEFBootstrap.TickAction.LEAVE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.TERMINATED));
        assertEquals(MCEFBootstrap.TickAction.SHOW_ERROR,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.FAILED));
        assertEquals(MCEFBootstrap.TickAction.NONE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.NOT_READY));
        assertEquals(MCEFBootstrap.TickAction.NONE,
                MCEFBootstrap.tickAction(MCEFLifecycle.State.INITIALIZING));
    }

    @Test
    void screenActionShowsPreparationUntilTerminalState() {
        assertEquals(MCEFBootstrap.ScreenAction.SHOW_PREPARING,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.NOT_READY, false, false));
        assertEquals(MCEFBootstrap.ScreenAction.SHOW_PREPARING,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.READY, true, false));
        assertEquals(MCEFBootstrap.ScreenAction.SHOW_PREPARING,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.INITIALIZING, true, false));
        assertEquals(MCEFBootstrap.ScreenAction.ALLOW,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.INITIALIZED, false, false));
        assertEquals(MCEFBootstrap.ScreenAction.ALLOW,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.SHUTTING_DOWN, false, false));
        assertEquals(MCEFBootstrap.ScreenAction.ALLOW,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.TERMINATED, false, false));
    }

    @Test
    void failedStateKeepsShowingErrorScreenUntilThePlayerDismissesIt() {
        assertFalse(MCEFBootstrap.isErrorScreenDismissed());
        for (int request = 0; request < 3; request++) {
            assertEquals(MCEFBootstrap.ScreenAction.SHOW_ERROR,
                    MCEFBootstrap.screenAction(MCEFLifecycle.State.FAILED,
                            MCEFBootstrap.isErrorScreenDismissed(), false));
        }

        MCEFBootstrap.markErrorScreenDismissed();

        assertTrue(MCEFBootstrap.isErrorScreenDismissed());
        assertEquals(MCEFBootstrap.ScreenAction.ALLOW,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.FAILED,
                        MCEFBootstrap.isErrorScreenDismissed(), false));
    }

    @Test
    void connectionStartupScreensPassWhileThePendingErrorSurvivesUntilANormalTransition() {
        assertFalse(MCEFBootstrap.isErrorScreenDismissed());

        assertEquals(MCEFBootstrap.ScreenAction.ALLOW,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.FAILED, false, true));
        assertFalse(MCEFBootstrap.isErrorScreenDismissed(),
                "allowing a connection screen must not consume the pending error");

        assertEquals(MCEFBootstrap.ScreenAction.SHOW_ERROR,
                MCEFBootstrap.screenAction(MCEFLifecycle.State.FAILED,
                        MCEFBootstrap.isErrorScreenDismissed(), false));
    }
}
