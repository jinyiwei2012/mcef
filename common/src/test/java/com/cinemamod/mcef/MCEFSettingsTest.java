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
}
