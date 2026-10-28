/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 */

package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFLifecycleTest {
    @Test
    void initializationIsSingleFlightAndFailureIsTerminal() {
        MCEFLifecycle lifecycle = new MCEFLifecycle();
        assertEquals(MCEFLifecycle.State.NOT_READY, lifecycle.getState());
        assertFalse(lifecycle.beginInitialization());
        assertTrue(lifecycle.markLibrariesReady());
        assertFalse(lifecycle.markLibrariesReady());
        assertTrue(lifecycle.beginInitialization());
        assertFalse(lifecycle.beginInitialization());

        IllegalStateException failure = new IllegalStateException("native unavailable");
        assertTrue(lifecycle.markInitializationFailed(failure));
        assertEquals(MCEFLifecycle.State.FAILED, lifecycle.getState());
        assertEquals(failure, lifecycle.getInitializationError());
        assertFalse(lifecycle.beginInitialization());
        assertFalse(lifecycle.markInitializationFailed(new RuntimeException()));
    }

    @Test
    void callbacksAreIsolatedAndLateCallbacksSeeTerminalResult() {
        MCEFLifecycle lifecycle = new MCEFLifecycle();
        AtomicInteger invoked = new AtomicInteger();
        AtomicReference<Boolean> lateResult = new AtomicReference<>();
        lifecycle.addCallback(success -> {
            throw new AssertionError("callback failure");
        });
        lifecycle.addCallback(success -> invoked.incrementAndGet());
        assertTrue(lifecycle.markLibrariesReady());
        assertTrue(lifecycle.beginInitialization());
        assertTrue(lifecycle.markInitialized());
        assertEquals(1, invoked.get());

        lifecycle.addCallback(lateResult::set);
        assertEquals(Boolean.TRUE, lateResult.get());
    }

    @Test
    void shutdownIsIdempotentAndDoesNotRewriteFailure() {
        MCEFLifecycle failed = new MCEFLifecycle();
        failed.markInitializationFailed(new RuntimeException("failed"));
        assertFalse(failed.beginShutdown());
        assertEquals(MCEFLifecycle.State.FAILED, failed.getState());

        MCEFLifecycle lifecycle = new MCEFLifecycle();
        lifecycle.markLibrariesReady();
        lifecycle.beginInitialization();
        lifecycle.markInitialized();
        assertTrue(lifecycle.beginShutdown());
        assertFalse(lifecycle.beginShutdown());
        lifecycle.markTerminated();
        assertEquals(MCEFLifecycle.State.TERMINATED, lifecycle.getState());
        assertFalse(lifecycle.beginShutdown());
        assertNull(lifecycle.getInitializationError());
    }

    @Test
    void callbacksAddedDuringOrAfterShutdownFailImmediately() {
        MCEFLifecycle lifecycle = new MCEFLifecycle();
        lifecycle.markLibrariesReady();
        lifecycle.beginInitialization();
        lifecycle.markInitialized();
        lifecycle.beginShutdown();

        AtomicReference<Boolean> shuttingDownResult = new AtomicReference<>();
        lifecycle.addCallback(shuttingDownResult::set);
        assertEquals(Boolean.FALSE, shuttingDownResult.get());

        lifecycle.markTerminated();
        AtomicReference<Boolean> terminatedResult = new AtomicReference<>();
        lifecycle.addCallback(terminatedResult::set);
        assertEquals(Boolean.FALSE, terminatedResult.get());
    }

    @Test
    void commitValidationRequiresExactlyFortyHexCharacters() {
        assertTrue(JcefCommitResolver.isValid("0123456789abcdef0123456789abcdef01234567"));
        assertFalse(JcefCommitResolver.isValid("0123456789abcdef"));
        assertFalse(JcefCommitResolver.isValid("0123456789abcdef0123456789abcdef0123456z"));
        assertFalse(JcefCommitResolver.isValid("-0123456789abcdef0123456789abcdef01234567"));
    }
}
