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

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Maintains reusable browser instances for callers that opt into sharing. */
public class BrowserPoolManager {
    private static final long CLEANUP_INTERVAL_MS = 60_000;

    private final Map<String, PooledBrowser> browserCache = new ConcurrentHashMap<>();
    private final LinkedHashMap<String, Long> lastAccessTime = new LinkedHashMap<>(16, 0.75f, true);
    private final int maxPoolSize;
    private final long browserTimeoutMs;
    private final ScheduledExecutorService cleanupExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mcef-browser-pool-cleanup");
        thread.setDaemon(true);
        return thread;
    });

    public BrowserPoolManager() {
        this(16, 300_000L);
    }

    public BrowserPoolManager(int maxPoolSize, long browserTimeoutMs) {
        this.maxPoolSize = Math.max(1, maxPoolSize);
        this.browserTimeoutMs = Math.max(30_000L, browserTimeoutMs);
        cleanupExecutor.scheduleAtFixedRate(this::cleanup, CLEANUP_INTERVAL_MS,
                CLEANUP_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public synchronized MCEFBrowser getBrowser(String url, boolean transparent, boolean shared, Object owner) {
        if (MCEF.getLifecycleState() != MCEFLifecycle.State.INITIALIZED) {
            throw new IllegalStateException("MCEF is not initialized");
        }
        String cacheKey = getCacheKey(url, transparent);
        PooledBrowser pooledBrowser = browserCache.get(cacheKey);
        if (pooledBrowser != null && pooledBrowser.shared && shared) {
            pooledBrowser.owners.add(owner);
            lastAccessTime.put(cacheKey, System.currentTimeMillis());
            MCEF.LOGGER.info("Reusing browser from pool for URL: {} (owners: {})", url, pooledBrowser.owners.size());
            return pooledBrowser.browser;
        }

        MCEFBrowser browser = MCEF.createBrowser(url, transparent);
        if (pooledBrowser != null) {
            cacheKey = cacheKey + "|" + System.nanoTime();
        }
        pooledBrowser = new PooledBrowser(browser, shared);
        pooledBrowser.owners.add(owner);
        browserCache.put(cacheKey, pooledBrowser);
        lastAccessTime.put(cacheKey, System.currentTimeMillis());
        MCEF.LOGGER.info("Created new browser for URL: {} (pool size: {})", url, browserCache.size());
        if (browserCache.size() > maxPoolSize) {
            cleanup();
        }
        return browser;
    }

    public synchronized void releaseBrowser(MCEFBrowser browser, Object owner) {
        for (Map.Entry<String, PooledBrowser> entry : browserCache.entrySet()) {
            PooledBrowser pooledBrowser = entry.getValue();
            if (pooledBrowser.browser != browser) {
                continue;
            }
            pooledBrowser.owners.remove(owner);
            lastAccessTime.put(entry.getKey(), System.currentTimeMillis());
            MCEF.LOGGER.info("Released browser (remaining owners: {})", pooledBrowser.owners.size());
            if (pooledBrowser.owners.isEmpty() && !pooledBrowser.shared) {
                browserCache.remove(entry.getKey());
                lastAccessTime.remove(entry.getKey());
                closeBrowser(browser);
                MCEF.LOGGER.info("Closed non-shared browser with no owners");
            }
            return;
        }
        closeBrowser(browser);
    }

    public synchronized void cleanup() {
        long now = System.currentTimeMillis();
        int totalBrowsers = browserCache.size();
        int sharedBrowsers = 0;
        int expiredBrowsers = 0;

        List<String> expiredKeys = new ArrayList<>();
        for (Map.Entry<String, Long> entry : lastAccessTime.entrySet()) {
            PooledBrowser pooledBrowser = browserCache.get(entry.getKey());
            if (pooledBrowser != null) {
                if (pooledBrowser.shared) {
                    sharedBrowsers++;
                }
                if (pooledBrowser.owners.isEmpty()
                        && now - entry.getValue() > browserTimeoutMs) {
                    expiredKeys.add(entry.getKey());
                }
            }
        }
        for (String key : expiredKeys) {
            PooledBrowser pooledBrowser = browserCache.remove(key);
            lastAccessTime.remove(key);
            if (pooledBrowser != null) {
                closeBrowser(pooledBrowser.browser);
                expiredBrowsers++;
            }
        }
        if (expiredBrowsers > 0) {
            MCEF.LOGGER.info("Pool cleanup: removed {}/{} browsers (shared: {}, remaining: {})",
                    expiredBrowsers, totalBrowsers, sharedBrowsers, browserCache.size());
        }
    }

    public synchronized void shutdown() {
        MCEF.LOGGER.info("Shutting down browser pool ({} browsers)", browserCache.size());
        cleanupExecutor.shutdown();
        try {
            if (!cleanupExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                cleanupExecutor.shutdownNow();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            cleanupExecutor.shutdownNow();
        }
        for (PooledBrowser pooledBrowser : browserCache.values()) {
            closeBrowser(pooledBrowser.browser);
        }
        browserCache.clear();
        lastAccessTime.clear();
    }

    /** CEF browsers must be closed on the client thread that pumps the CEF message loop. */
    private static void closeBrowser(MCEFBrowser browser) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.isSameThread()) {
            browser.close(true);
        } else {
            minecraft.execute(() -> browser.close(true));
        }
    }

    private String getCacheKey(String url, boolean transparent) {
        return url + "|" + transparent;
    }

    private static final class PooledBrowser {
        private final MCEFBrowser browser;
        private final Set<Object> owners = Collections.synchronizedSet(new HashSet<>());
        private final boolean shared;

        private PooledBrowser(MCEFBrowser browser, boolean shared) {
            this.browser = browser;
            this.shared = shared;
        }
    }
}
