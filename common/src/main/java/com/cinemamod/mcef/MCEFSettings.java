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

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MCEFSettings {
    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mcef-settings-save");
        thread.setDaemon(true);
        return thread;
    });

    private static final int SETTINGS_VERSION = 1;
    private static final int MAX_USER_AGENT_LENGTH = 512;
    private static final String NULL_LITERAL = "null";
    private static final String NONE_LITERAL = "none";
    private static final String DEFAULT_MIRROR = "https://mcef.luotianyi.xin";
    private static final String DEFAULT_FALLBACK_MIRROR = "https://mcef-r2.luotianyi.xin";
    private static final String DEFAULT_OFFICIAL_MIRROR = "https://mcef-download.cinemamod.com";
    private static final long DEFAULT_PROBE_BYTES = 1_048_576L;
    private static final long MIN_PROBE_BYTES = 65_536L;
    private static final long MAX_PROBE_BYTES = 16_777_216L;
    private static final int DEFAULT_PROBE_TIMEOUT_MS = 10_000;
    private static final int MIN_PROBE_TIMEOUT_MS = 1_000;
    private static final int MAX_PROBE_TIMEOUT_MS = 60_000;
    private static final int DEFAULT_DOWNLOAD_THREADS = 4;
    private static final int MIN_DOWNLOAD_THREADS = 1;
    private static final int MAX_DOWNLOAD_THREADS = 16;
    private static final int DEFAULT_BROWSER_POOL_MAX = 16;
    private static final int MIN_BROWSER_POOL_MAX = 1;
    private static final int MAX_BROWSER_POOL_MAX = 256;
    private static final long DEFAULT_BROWSER_POOL_TIMEOUT_MS = 300_000L;
    private static final long MIN_BROWSER_POOL_TIMEOUT_MS = 30_000L;
    private static final long MAX_BROWSER_POOL_TIMEOUT_MS = 3_600_000L;

    private final Path path;
    private final Object lock = new Object();
    private final AtomicBoolean saveQueued = new AtomicBoolean(false);
    private int settingsVersion = SETTINGS_VERSION;
    private boolean skipDownload;
    private String downloadMirror;
    private String fallbackMirror;
    private boolean allowOfficialFallback;
    private long probeBytes;
    private int probeTimeoutMs;
    private int downloadThreads;
    private boolean fastVerify;
    private int browserPoolMax;
    private long browserPoolTimeoutMs;
    private String userAgent;
    private boolean useCache;

    public MCEFSettings() {
        this(MCEFPaths.settingsFile());
    }

    MCEFSettings(Path path) {
        this.path = path;
        skipDownload = false;
        downloadMirror = DEFAULT_MIRROR;
        fallbackMirror = DEFAULT_FALLBACK_MIRROR;
        allowOfficialFallback = false;
        probeBytes = DEFAULT_PROBE_BYTES;
        probeTimeoutMs = DEFAULT_PROBE_TIMEOUT_MS;
        downloadThreads = DEFAULT_DOWNLOAD_THREADS;
        fastVerify = true;
        browserPoolMax = DEFAULT_BROWSER_POOL_MAX;
        browserPoolTimeoutMs = DEFAULT_BROWSER_POOL_TIMEOUT_MS;
        userAgent = null;
        useCache = true;
    }

    private static void registerShutdownHook() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            SAVE_EXECUTOR.shutdown();
            try {
                if (!SAVE_EXECUTOR.awaitTermination(5, TimeUnit.SECONDS)) {
                    SAVE_EXECUTOR.shutdownNow();
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        }, "mcef-settings-shutdown"));
    }

    static {
        registerShutdownHook();
    }

    public boolean isSkipDownload() {
        synchronized (lock) { return skipDownload; }
    }

    public void setSkipDownload(boolean value) {
        synchronized (lock) { skipDownload = value; }
        saveAsync();
    }

    public String getDownloadMirror() {
        synchronized (lock) { return downloadMirror; }
    }

    public void setDownloadMirror(String value) {
        String validated = validateMirror(value);
        synchronized (lock) { downloadMirror = validated; }
        saveAsync();
    }

    public String getFallbackMirror() {
        synchronized (lock) { return fallbackMirror; }
    }

    public String getOfficialMirror() {
        return DEFAULT_OFFICIAL_MIRROR;
    }

    public void setFallbackMirror(String value) {
        String validated = validateMirror(value);
        synchronized (lock) { fallbackMirror = validated; }
        saveAsync();
    }

    public boolean isAllowOfficialFallback() {
        synchronized (lock) { return allowOfficialFallback; }
    }

    public void setAllowOfficialFallback(boolean value) {
        synchronized (lock) { allowOfficialFallback = value; }
        saveAsync();
    }

    public long getProbeBytes() {
        synchronized (lock) { return probeBytes; }
    }

    public void setProbeBytes(long value) {
        synchronized (lock) { probeBytes = clamp(value, MIN_PROBE_BYTES, MAX_PROBE_BYTES); }
        saveAsync();
    }

    public int getProbeTimeoutMs() {
        synchronized (lock) { return probeTimeoutMs; }
    }

    public void setProbeTimeoutMs(int value) {
        synchronized (lock) { probeTimeoutMs = clamp(value, MIN_PROBE_TIMEOUT_MS, MAX_PROBE_TIMEOUT_MS); }
        saveAsync();
    }

    public int getDownloadThreads() {
        synchronized (lock) { return downloadThreads; }
    }

    public void setDownloadThreads(int value) {
        synchronized (lock) { downloadThreads = clamp(value, MIN_DOWNLOAD_THREADS, MAX_DOWNLOAD_THREADS); }
        saveAsync();
    }

    public boolean isFastVerify() {
        synchronized (lock) { return fastVerify; }
    }

    public void setFastVerify(boolean value) {
        synchronized (lock) { fastVerify = value; }
        saveAsync();
    }

    public int getBrowserPoolMax() {
        synchronized (lock) { return browserPoolMax; }
    }

    public void setBrowserPoolMax(int value) {
        synchronized (lock) { browserPoolMax = clamp(value, MIN_BROWSER_POOL_MAX, MAX_BROWSER_POOL_MAX); }
        saveAsync();
    }

    public long getBrowserPoolTimeoutMs() {
        synchronized (lock) { return browserPoolTimeoutMs; }
    }

    public void setBrowserPoolTimeoutMs(long value) {
        synchronized (lock) {
            browserPoolTimeoutMs = clamp(value, MIN_BROWSER_POOL_TIMEOUT_MS, MAX_BROWSER_POOL_TIMEOUT_MS);
        }
        saveAsync();
    }

    public String getUserAgent() {
        synchronized (lock) { return userAgent; }
    }

    public void setUserAgent(String value) {
        String validated = validateUserAgent(value);
        synchronized (lock) { userAgent = validated; }
        saveAsync();
    }

    public boolean isUsingCache() {
        synchronized (lock) { return useCache; }
    }

    public void setUseCache(boolean value) {
        synchronized (lock) { useCache = value; }
        saveAsync();
    }

    private static String validateMirror(String value) {
        if (value == null || value.isBlank() || NULL_LITERAL.equalsIgnoreCase(value)
                || NONE_LITERAL.equalsIgnoreCase(value)) {
            return null;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) || uri.getHost() == null) {
                MCEF.getLogger().warn("Invalid mirror URL scheme or host, disabling source: {}", value);
                return null;
            }
        } catch (URISyntaxException error) {
            MCEF.getLogger().warn("Invalid mirror URL syntax, disabling source: {}", value, error);
            return null;
        }
        return value;
    }

    private static String validateUserAgent(String value) {
        String normalized = nullable(value);
        if (normalized == null) {
            return null;
        }
        if (normalized.length() > MAX_USER_AGENT_LENGTH) {
            MCEF.getLogger().warn("User agent too long, truncating to {} characters", MAX_USER_AGENT_LENGTH);
            return normalized.substring(0, MAX_USER_AGENT_LENGTH);
        }
        return normalized;
    }

    public void saveAsync() {
        if (!saveQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            SAVE_EXECUTOR.execute(() -> {
                saveQueued.set(false);
                try {
                    save();
                } catch (IOException error) {
                    MCEF.getLogger().error("Failed to save MCEF settings", error);
                }
            });
        } catch (RejectedExecutionException error) {
            saveQueued.set(false);
            MCEF.getLogger().warn("MCEF settings save executor is shut down; settings were not saved");
        }
    }

    public void save() throws IOException {
        synchronized (lock) {
            Properties properties = new Properties();
            properties.setProperty("settings-version", Integer.toString(SETTINGS_VERSION));
            properties.setProperty("skip-download", Boolean.toString(skipDownload));
            properties.setProperty("download-mirror", downloadMirror == null ? NONE_LITERAL : downloadMirror);
            properties.setProperty("fallback-mirror", fallbackMirror == null ? NONE_LITERAL : fallbackMirror);
            properties.setProperty("allow-official-fallback", Boolean.toString(allowOfficialFallback));
            properties.setProperty("probe-bytes", Long.toString(probeBytes));
            properties.setProperty("probe-timeout-ms", Integer.toString(probeTimeoutMs));
            properties.setProperty("download-threads", Integer.toString(downloadThreads));
            properties.setProperty("fast-verify", Boolean.toString(fastVerify));
            properties.setProperty("browser-pool-max", Integer.toString(browserPoolMax));
            properties.setProperty("browser-pool-timeout-ms", Long.toString(browserPoolTimeoutMs));
            if (userAgent != null) properties.setProperty("user-agent", userAgent);
            properties.setProperty("use-cache", Boolean.toString(useCache));

            Files.createDirectories(path.getParent());
            MCEFAtomicFiles.writeAtomically(path, output -> properties.store(output, null));
        }
    }

    public void load() throws IOException {
        if (!Files.exists(path)) {
            save();
            return;
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            properties.load(input);
        } catch (IOException | IllegalArgumentException error) {
            MCEF.getLogger().error("Keeping damaged MCEF settings file: {}", path, error);
            return;
        }
        // Check for version and migrate if needed
        String versionStr = properties.getProperty("settings-version");
        int version = 0;
        try {
            if (versionStr != null) {
                version = Integer.parseInt(versionStr.trim());
            }
        } catch (NumberFormatException ignored) {
            // Old settings file without version - treat as version 0
        }

        if (version < SETTINGS_VERSION) {
            migrateProperties(properties, version);
        }

        synchronized (lock) {
            settingsVersion = SETTINGS_VERSION;
            skipDownload = Boolean.parseBoolean(properties.getProperty("skip-download", "false"));
            downloadMirror = mirrorOrDefault(properties.getProperty("download-mirror"), DEFAULT_MIRROR);
            fallbackMirror = mirrorOrDefault(properties.getProperty("fallback-mirror"), DEFAULT_FALLBACK_MIRROR);
            allowOfficialFallback = Boolean.parseBoolean(properties.getProperty("allow-official-fallback", "false"));
            probeBytes = clamp(parseLong(properties.getProperty("probe-bytes"), DEFAULT_PROBE_BYTES),
                    MIN_PROBE_BYTES, MAX_PROBE_BYTES);
            probeTimeoutMs = clamp(parseInt(properties.getProperty("probe-timeout-ms"), DEFAULT_PROBE_TIMEOUT_MS),
                    MIN_PROBE_TIMEOUT_MS, MAX_PROBE_TIMEOUT_MS);
            downloadThreads = clamp(parseInt(properties.getProperty("download-threads"),
                            DEFAULT_DOWNLOAD_THREADS),
                    MIN_DOWNLOAD_THREADS, MAX_DOWNLOAD_THREADS);
            fastVerify = Boolean.parseBoolean(properties.getProperty("fast-verify", "true"));
            browserPoolMax = clamp(parseInt(properties.getProperty("browser-pool-max"), DEFAULT_BROWSER_POOL_MAX),
                    MIN_BROWSER_POOL_MAX, MAX_BROWSER_POOL_MAX);
            browserPoolTimeoutMs = clamp(parseLong(properties.getProperty("browser-pool-timeout-ms"),
                            DEFAULT_BROWSER_POOL_TIMEOUT_MS),
                    MIN_BROWSER_POOL_TIMEOUT_MS, MAX_BROWSER_POOL_TIMEOUT_MS);
            userAgent = nullable(properties.getProperty("user-agent"));
            useCache = Boolean.parseBoolean(properties.getProperty("use-cache", "true"));
        }
    }

    private void migrateProperties(Properties properties, int fromVersion) {
        if (fromVersion == 0) {
            // Version 0 to 1: Add settings-version, strip any legacy "null" string values
            if (NULL_LITERAL.equalsIgnoreCase(properties.getProperty("download-mirror"))) {
                properties.setProperty("download-mirror", DEFAULT_MIRROR);
            }
            if (NULL_LITERAL.equalsIgnoreCase(properties.getProperty("user-agent"))) {
                properties.remove("user-agent");
            }
            properties.setProperty("settings-version", Integer.toString(SETTINGS_VERSION));
        }
    }

    private static String mirrorOrDefault(String value, String defaultValue) {
        return value == null ? defaultValue : validateMirror(value);
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static long parseLong(String value, long defaultValue) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            return defaultValue;
        }
    }

    private static int parseInt(String value, int defaultValue) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException error) {
            return defaultValue;
        }
    }

    private static String nullable(String value) {
        return value == null || NULL_LITERAL.equalsIgnoreCase(value) ? null : value;
    }
}
