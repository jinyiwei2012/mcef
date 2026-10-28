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
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MCEFSettings {
    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "mcef-settings-save");
        thread.setDaemon(true);
        return thread;
    });

    private static final int SETTINGS_VERSION = 1;
    private static final int MAX_USER_AGENT_LENGTH = 512;
    private static final String NULL_LITERAL = "null";
    private static final String DEFAULT_MIRROR = "https://mcef-download.cinemamod.com";

    private final Path path;
    private final Object lock = new Object();
    private int settingsVersion = SETTINGS_VERSION;
    private boolean skipDownload;
    private String downloadMirror;
    private String userAgent;
    private boolean useCache;

    public MCEFSettings() {
        this(MCEFPaths.settingsFile());
    }

    MCEFSettings(Path path) {
        this.path = path;
        skipDownload = false;
        downloadMirror = DEFAULT_MIRROR;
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
        if (value == null || value.isBlank() || NULL_LITERAL.equalsIgnoreCase(value)) {
            return DEFAULT_MIRROR;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) || uri.getHost() == null) {
                MCEF.getLogger().warn("Invalid mirror URL scheme or host, using default: {}", value);
                return DEFAULT_MIRROR;
            }
        } catch (URISyntaxException error) {
            MCEF.getLogger().warn("Invalid mirror URL syntax, using default: {}", value, error);
            return DEFAULT_MIRROR;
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
        SAVE_EXECUTOR.execute(() -> {
            try {
                save();
            } catch (IOException error) {
                MCEF.getLogger().error("Failed to save MCEF settings", error);
            }
        });
    }

    public void save() throws IOException {
        Properties properties = new Properties();
        synchronized (lock) {
            properties.setProperty("settings-version", Integer.toString(SETTINGS_VERSION));
            properties.setProperty("skip-download", Boolean.toString(skipDownload));
            properties.setProperty("download-mirror", downloadMirror);
            if (userAgent != null) properties.setProperty("user-agent", userAgent);
            properties.setProperty("use-cache", Boolean.toString(useCache));
        }
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (OutputStream output = Files.newOutputStream(temporary)) {
            properties.store(output, null);
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException error) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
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
            downloadMirror = defaultMirror(properties.getProperty("download-mirror"));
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

    private static String defaultMirror(String value) {
        return value == null || value.isBlank() || NULL_LITERAL.equalsIgnoreCase(value)
                ? DEFAULT_MIRROR : value;
    }

    private static String nullable(String value) {
        return value == null || NULL_LITERAL.equalsIgnoreCase(value) ? null : value;
    }
}
