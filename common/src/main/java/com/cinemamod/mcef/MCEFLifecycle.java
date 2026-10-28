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

import com.cinemamod.mcef.listeners.MCEFInitListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/** Thread-safe lifecycle state and callback coordination for MCEF. */
public final class MCEFLifecycle {
    public enum State {
        NOT_READY,
        READY,
        INITIALIZING,
        INITIALIZED,
        FAILED,
        SHUTTING_DOWN,
        TERMINATED
    }

    private final Object lock = new Object();
    private final List<MCEFInitListener> callbacks = new CopyOnWriteArrayList<>();
    private State state = State.NOT_READY;
    private Throwable initializationError;
    private int failedCallbacks;

    public State getState() {
        synchronized (lock) {
            return state;
        }
    }

    public Throwable getInitializationError() {
        synchronized (lock) {
            return initializationError;
        }
    }

    public int getFailedCallbackCount() {
        synchronized (lock) {
            return failedCallbacks;
        }
    }

    public int getPendingCallbackCount() {
        synchronized (lock) {
            return callbacks.size();
        }
    }

    public void addCallback(MCEFInitListener callback) {
        Objects.requireNonNull(callback, "callback");
        State terminalState;
        synchronized (lock) {
            terminalState = state == State.INITIALIZED ? State.INITIALIZED
                    : state == State.FAILED || state == State.SHUTTING_DOWN || state == State.TERMINATED
                    ? State.FAILED : null;
            if (terminalState == null) {
                callbacks.add(callback);
                return;
            }
        }
        notifyCallback(callback, terminalState == State.INITIALIZED);
    }

    public boolean markLibrariesReady() {
        synchronized (lock) {
            if (state != State.NOT_READY) {
                return false;
            }
            state = State.READY;
            return true;
        }
    }

    public boolean beginInitialization() {
        synchronized (lock) {
            if (state != State.READY) {
                return false;
            }
            state = State.INITIALIZING;
            return true;
        }
    }

    public boolean markInitialized() {
        List<MCEFInitListener> pending;
        synchronized (lock) {
            if (state != State.INITIALIZING) {
                return false;
            }
            state = State.INITIALIZED;
            pending = new ArrayList<>(callbacks);
            callbacks.clear();
        }
        notifyCallbacks(pending, true);
        return true;
    }

    public boolean markInitializationFailed(Throwable error) {
        List<MCEFInitListener> pending;
        synchronized (lock) {
            if (state == State.FAILED) {
                return false;
            }
            if (state != State.NOT_READY && state != State.READY && state != State.INITIALIZING) {
                return false;
            }
            initializationError = error;
            state = State.FAILED;
            pending = new ArrayList<>(callbacks);
            callbacks.clear();
        }
        notifyCallbacks(pending, false);
        return true;
    }

    public boolean beginShutdown() {
        synchronized (lock) {
            if (state != State.INITIALIZED) {
                return false;
            }
            state = State.SHUTTING_DOWN;
            return true;
        }
    }

    public void markTerminated() {
        synchronized (lock) {
            state = State.TERMINATED;
        }
    }

    private void notifyCallbacks(List<MCEFInitListener> pending, boolean successful) {
        for (MCEFInitListener callback : pending) {
            notifyCallback(callback, successful);
        }
    }

    private void notifyCallback(MCEFInitListener callback, boolean successful) {
        try {
            callback.onInit(successful);
        } catch (VirtualMachineError | ThreadDeath fatal) {
            // JVM-level errors must never be swallowed by user callback isolation
            throw fatal;
        } catch (Throwable error) {
            MCEF.getLogger().error("MCEF initialization callback failed for {}", callback.getClass().getName(), error);
            synchronized (lock) {
                failedCallbacks++;
            }
        }
    }
}
