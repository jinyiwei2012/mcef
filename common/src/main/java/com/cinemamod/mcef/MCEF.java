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
import net.minecraft.client.Minecraft;
import org.cef.CefApp;
import org.cef.CefApp.CefAppState;
import org.cef.misc.CefCursorType;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * An API to create Chromium web browsers in Minecraft. Uses
 * a modified version of java-cef (Java Chromium Embedded Framework).
 */
public final class MCEF {
    public static final Logger LOGGER = LoggerFactory.getLogger("MCEF");
    private static volatile MCEFSettings settings;
    private static MCEFApp app;
    private static MCEFClient client;
    private static BrowserPoolManager browserPool;

    private static final MCEFLifecycle LIFECYCLE = new MCEFLifecycle();
    private static final Object NATIVE_LOCK = new Object();
    private static volatile Thread nativeThread;
    private static final ThreadLocal<Boolean> IN_ASSERTION = ThreadLocal.withInitial(() -> false);

    /** How long CEF gets to finish native destruction before shutdown gives up. */
    private static final long SHUTDOWN_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(2);
    /** Delay between message-loop pumps while waiting for CEF to terminate. */
    private static final long SHUTDOWN_PUMP_INTERVAL_MS = 10;

    public static void scheduleForInit(MCEFInitListener task) {
        LIFECYCLE.addCallback(task);
    }

    public static MCEFLifecycle.State getLifecycleState() {
        return LIFECYCLE.getState();
    }

    public static String getInitializationError() {
        Throwable error = LIFECYCLE.getInitializationError();
        return error == null ? null : error.toString();
    }

    public static void markLibrariesReady() {
        LIFECYCLE.markLibrariesReady();
    }

    public static void markInitializationFailed(Throwable error) {
        LIFECYCLE.markInitializationFailed(error);
    }

    public static Logger getLogger() {
        return LOGGER;
    }

    /**
     * Get access to various settings for MCEF.
     * @return Returns the existing {@link MCEFSettings} or creates a new {@link MCEFSettings} and loads from disk (blocking)
     */
    public static MCEFSettings getSettings() {
        MCEFSettings current = settings;
        if (current == null) {
            synchronized (MCEF.class) {
                current = settings;
                if (current == null) {
                    current = new MCEFSettings();
                    try {
                        current.load();
                    } catch (IOException error) {
                        LOGGER.error("Failed to load MCEF settings", error);
                    }
                    settings = current;
                }
            }
        }
        return current;
    }

    /**
     * This gets called by {@link com.cinemamod.mcef.mixins.CefInitMixin}.
     * This should not be called by anything else.
     */
    public static boolean initialize() {
        if (!LIFECYCLE.beginInitialization()) {
            return getLifecycleState() == MCEFLifecycle.State.INITIALIZED;
        }
        try {
            MCEFPlatform platform = MCEFPlatform.getPlatform();
            platform.requireDesktopJcef();
            MCEF.getLogger().info("Initializing CEF on {}...", platform.getNormalizedName());
            if (!Minecraft.getInstance().isSameThread()) {
                throw new IllegalStateException("CEF must be initialized on the Minecraft thread");
            }
            nativeThread = Thread.currentThread();
            synchronized (NATIVE_LOCK) {
                if (!CefUtil.init()) {
                    cleanupFailedInitialization();
                    if (getLifecycleState() != MCEFLifecycle.State.FAILED) {
                        markInitializationFailed(new IllegalStateException("CEF initialization failed"));
                    }
                    return false;
                }
                app = new MCEFApp(CefUtil.getCefApp());
                client = new MCEFClient(CefUtil.getCefClient());
                MCEFSettings currentSettings = getSettings();
                browserPool = new BrowserPoolManager(currentSettings.getBrowserPoolMax(),
                        currentSettings.getBrowserPoolTimeoutMs());
                app.getHandle().registerSchemeHandlerFactory(
                        "mod", "", (browser, frame, url, request) -> new ModScheme(request.getURL()));
                if (platform.isMacOS()) {
                    CefUtil.getCefApp().macOSTerminationRequestRunnable =
                            () -> Minecraft.getInstance().execute(Minecraft.getInstance()::stop);
                }
                LIFECYCLE.markInitialized();
                MCEF.getLogger().info("Chromium Embedded Framework initialized");
                return true;
            }
        } catch (RuntimeException | LinkageError error) {
            synchronized (NATIVE_LOCK) {
                cleanupFailedInitialization();
            }
            markInitializationFailed(error);
            MCEF.getLogger().error("Could not initialize Chromium Embedded Framework", error);
            return false;
        }
    }

    /**
     * Will assert that MCEF has been initialized; throws a {@link RuntimeException} if not.
     * @return the {@link MCEFApp} instance
     */
    public static MCEFApp getApp() {
        assertInitialized();
        return app;
    }

    /**
     * Will assert that MCEF has been initialized; throws a {@link RuntimeException} if not.
     * @return the {@link MCEFClient} instance
     */
    public static MCEFClient getClient() {
        assertInitialized();
        return client;
    }

    /**
     * Will assert that MCEF has been initialized; throws a {@link RuntimeException} if not.
     * Creates a new Chromium web browser with some starting URL. Can set it to be transparent rendering.
     * @return the {@link MCEFBrowser} web browser instance
     */
    public static MCEFBrowser createBrowser(String url, boolean transparent) {
        assertInitialized();
        MCEFBrowser browser = new MCEFBrowser(client, url, transparent);
        browser.setCloseAllowed();
        browser.createImmediately();
        return browser;
    }

    /**
     * Will assert that MCEF has been initialized; throws a {@link RuntimeException} if not.
     * Creates a new Chromium web browser with some starting URL, width, and height.
     * Can set it to be transparent rendering.
     * @return the {@link MCEFBrowser} web browser instance
     */
    public static MCEFBrowser createBrowser(String url, boolean transparent, int width, int height) {
        assertInitialized();
        MCEFBrowser browser = new MCEFBrowser(client, url, transparent);
        browser.setCloseAllowed();
        browser.createImmediately();
        browser.resize(width, height);
        return browser;
    }

    public static MCEFBrowser getBrowserFromPool(
            String url, boolean transparent, boolean shared, Object owner) {
        assertInitialized();
        if (browserPool == null) {
            MCEF.getLogger().warn("Browser pool not initialized, creating browser directly");
            return createBrowser(url, transparent);
        }
        return browserPool.getBrowser(url, transparent, shared, owner);
    }

    public static void releaseBrowserToPool(MCEFBrowser browser, Object owner) {
        if (browserPool != null) {
            browserPool.releaseBrowser(browser, owner);
        } else {
            MCEF.getLogger().warn("Browser pool not initialized, closing browser directly");
            browser.close(true);
        }
    }

    /**
     * Check if MCEF is initialized.
     * @return true if MCEF is initialized correctly, false if not
     */
    public static boolean isInitialized() {
        return getLifecycleState() == MCEFLifecycle.State.INITIALIZED;
    }

    /**
     * Request a shutdown of MCEF/CEF. Nothing will happen if not initialized.
     */
    public static void shutdown() {
        if (nativeThread != Thread.currentThread()) {
            MCEF.getLogger().warn("Ignoring CEF shutdown request from a non-native thread");
            return;
        }
        if (!LIFECYCLE.beginShutdown()) {
            return;
        }
        synchronized (NATIVE_LOCK) {
            if (browserPool != null) {
                browserPool.shutdown();
                browserPool = null;
            }
            CefUtil.shutdown();
            client = null;
            if (app != null && nativeThread == Thread.currentThread()) {
                awaitCefTermination(app.getHandle());
                if (app.getHandle().getState() != CefAppState.TERMINATED) {
                    MCEF.getLogger().warn("CEF shutdown timed out before native destruction completed");
                }
            }
            if (app == null || app.getHandle().getState() == CefAppState.TERMINATED) {
                app = null;
                LIFECYCLE.markTerminated();
            }
        }
    }

    /**
     * Pumps the CEF message loop until native destruction finishes or the shutdown budget elapses.
     * CEF requires the loop to keep spinning while it tears itself down.
     */
    private static void awaitCefTermination(CefApp app) {
        long deadline = System.nanoTime() + SHUTDOWN_TIMEOUT_NANOS;
        while (app.getState() != CefAppState.TERMINATED && System.nanoTime() < deadline) {
            app.N_DoMessageLoopWork();
            try {
                Thread.sleep(SHUTDOWN_PUMP_INTERVAL_MS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public static void pumpMessageLoop() {
        synchronized (NATIVE_LOCK) {
            if (nativeThread != Thread.currentThread()) {
                return;
            }
            MCEFLifecycle.State state = getLifecycleState();
            if (state != MCEFLifecycle.State.INITIALIZED
                    && state != MCEFLifecycle.State.SHUTTING_DOWN) {
                return;
            }
            MCEFApp currentApp = app;
            if (currentApp == null) {
                return;
            }
            CefAppState cefState = currentApp.getHandle().getState();
            if (cefState == CefAppState.TERMINATED) {
                if (state == MCEFLifecycle.State.SHUTTING_DOWN) {
                    LIFECYCLE.markTerminated();
                    app = null;
                }
                return;
            }
            currentApp.getHandle().N_DoMessageLoopWork();
            if (state == MCEFLifecycle.State.SHUTTING_DOWN
                    && currentApp.getHandle().getState() == CefAppState.TERMINATED) {
                LIFECYCLE.markTerminated();
                app = null;
            }
        }
    }

    /**
     * Check if MCEF has been initialized, throws a {@link RuntimeException} if not.
     */
    private static void assertInitialized() {
        if (IN_ASSERTION.get()) {
            return; // Prevent recursive assertions
        }
        IN_ASSERTION.set(true);
        try {
            MCEFLifecycle.State state = getLifecycleState();
            if (state == MCEFLifecycle.State.INITIALIZED) {
                return;
            }
            Throwable error = LIFECYCLE.getInitializationError();
            String message = "Chromium Embedded Framework is not initialized (state: " + state + ")";
            if (error != null) {
                throw new RuntimeException(message, error);
            }
            throw new RuntimeException(message);
        } finally {
            IN_ASSERTION.set(false);
        }
    }

    private static void cleanupFailedInitialization() {
        if (browserPool != null) {
            try {
                browserPool.shutdown();
            } catch (RuntimeException | LinkageError error) {
                MCEF.getLogger().error("Could not shut down browser pool after CEF initialization failure", error);
            }
            browserPool = null;
        }
        client = null;
        app = null;
        CefUtil.shutdown();
    }

    /**
     * Get the git commit hash of the java-cef code (either from MANIFEST.MF or from the git repo on-disk if in a
     * development environment). Used for downloading the java-cef release.
     * @return The git commit hash of java-cef
     * @throws IOException
     */
    public static String getJavaCefCommit() throws IOException {
        return JcefCommitResolver.resolve();
    }

    /**
     * Helper method to get a GLFW cursor handle for the given {@link CefCursorType} cursor type.
     * Standard cursors are cached per type for the lifetime of the process (one bounded handle
     * per CEF cursor type); they are created on the caller's thread, which must own the GLFW state.
     */
    static long getGLFWCursorHandle(CefCursorType cursorType) {
        return CEF_TO_GLFW_CURSORS.computeIfAbsent(cursorType,
                type -> GLFW.glfwCreateStandardCursor(type.glfwId));
    }
    private static final ConcurrentHashMap<CefCursorType, Long> CEF_TO_GLFW_CURSORS = new ConcurrentHashMap<>();
}
