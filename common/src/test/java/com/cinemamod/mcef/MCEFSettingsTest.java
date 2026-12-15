package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class MCEFSettingsTest {
    @TempDir
    Path tempDirectory;

    @Test
    void concurrentSavesUseUniqueTemporaryFilesAndLeaveValidSettings() throws Exception {
        Path settingsFile = tempDirectory.resolve("config").resolve("mcef.properties");
        MCEFSettings settings = new MCEFSettings(settingsFile);
        int threads = 8;
        int savesPerThread = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int thread = 0; thread < threads; thread++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int save = 0; save < savesPerThread; save++) {
                        settings.save();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(settingsFile)) {
            properties.load(input);
        }
        assertEquals("1", properties.getProperty("settings-version"));
        assertEquals("true", properties.getProperty("fast-verify"));
        try (Stream<Path> files = Files.list(settingsFile.getParent())) {
            assertEquals(List.of("mcef.properties"),
                    files.map(path -> path.getFileName().toString()).sorted().toList());
        }
    }

    @Test
    void settersClampValuesAndAsyncSaveCoalescesLatestValues() throws Exception {
        Path settingsFile = tempDirectory.resolve("async").resolve("mcef.properties");
        MCEFSettings settings = new MCEFSettings(settingsFile);

        settings.setProbeBytes(1);
        assertEquals(65_536L, settings.getProbeBytes());
        settings.setProbeBytes(Long.MAX_VALUE);
        assertEquals(16_777_216L, settings.getProbeBytes());
        settings.setDownloadThreads(999);
        assertEquals(16, settings.getDownloadThreads());
        settings.setProbeTimeoutMs(0);
        assertEquals(1_000, settings.getProbeTimeoutMs());
        settings.setBrowserPoolTimeoutMs(1);
        assertEquals(30_000L, settings.getBrowserPoolTimeoutMs());
        settings.setAllowOfficialFallback(true);
        settings.setFastVerify(false);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        Properties persisted = null;
        while (System.nanoTime() < deadline) {
            if (Files.isRegularFile(settingsFile)) {
                Properties candidate = new Properties();
                try (InputStream input = Files.newInputStream(settingsFile)) {
                    candidate.load(input);
                }
                if ("false".equals(candidate.getProperty("fast-verify"))
                        && "true".equals(candidate.getProperty("allow-official-fallback"))) {
                    persisted = candidate;
                    break;
                }
            }
            Thread.sleep(10);
        }
        assertNotNull(persisted, "async saves should eventually persist the latest setter values");
        assertEquals("16777216", persisted.getProperty("probe-bytes"));
        assertEquals("16", persisted.getProperty("download-threads"));
        assertEquals("30000", persisted.getProperty("browser-pool-timeout-ms"));
    }
}
