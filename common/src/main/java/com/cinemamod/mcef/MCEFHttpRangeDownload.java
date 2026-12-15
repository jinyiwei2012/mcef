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

import com.cinemamod.mcef.internal.MCEFDownloadListener;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/** Source probe and multi-range archive download helpers. */
final class MCEFHttpRangeDownload {
    private MCEFHttpRangeDownload() {
    }

    /**
     * Quickly checks that a source can deliver the first bytes of an archive. A source that
     * stalls on a large file often still answers HEAD requests, so a small range probe is a
     * better health signal than a HEAD.
     */
    static boolean probe(String urlString, long probeBytes, int timeoutMs) {
        HttpURLConnection connection = null;
        try {
            connection = MCEFHttpFetcher.openConnection(urlString, false,
                    new MCEFHttpFetcher.RequestOptions(timeoutMs, timeoutMs, "GET",
                            Map.of("Range", "bytes=0-" + Math.max(0L, probeBytes - 1L))));
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK && status != 206) {
                return false;
            }
            long target = probeBytes;
            long contentLength = connection.getContentLengthLong();
            if (contentLength >= 0) {
                target = Math.min(probeBytes, contentLength);
            }
            if (target <= 0) {
                return false;
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            long read = 0L;
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                byte[] buffer = new byte[MCEFHttpFetcher.BUFFER_SIZE];
                while (read < target) {
                    if (System.currentTimeMillis() > deadline) {
                        return false;
                    }
                    int count = input.read(buffer, 0, (int) Math.min(buffer.length, target - read));
                    if (count < 0) {
                        break;
                    }
                    read += count;
                }
            }
            return read >= target;
        } catch (IOException error) {
            MCEF.getLogger().debug("java-cef source probe failed for {}: {}", urlString, error.toString());
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * Downloads an archive with several range connections. Falls back to the single-connection
     * path when the server does not support ranges, the size is unknown, or any part fails.
     */
    static String downloadFileMulti(String urlString, Path outputFile, long maximumBytes, int threads)
            throws IOException {
        if (threads <= 1) {
            return MCEFHttpFetcher.downloadFile(urlString, outputFile, maximumBytes);
        }
        long length = contentLength(urlString);
        if (!canDownloadInParts(urlString, length, maximumBytes)) {
            return MCEFHttpFetcher.downloadFile(urlString, outputFile, maximumBytes);
        }
        MCEF.getLogger().info("Multi-part download {} ({} bytes, {} parts)", urlString, length, threads);
        preallocate(outputFile, length);
        AtomicLong downloaded = new AtomicLong();
        ExecutorService executor = newPartExecutor(threads);
        List<Future<?>> futures = new ArrayList<>();
        try {
            downloadParts(urlString, outputFile, length, threads, executor, futures, downloaded);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            cancelParts(futures, executor);
            deleteQuietly(outputFile);
            throw new IOException("Interrupted while downloading " + urlString, error);
        } catch (Exception error) {
            cancelParts(futures, executor);
            deleteQuietly(outputFile);
            MCEF.getLogger().warn("Multi-part download failed, falling back to single connection", error);
            return MCEFHttpFetcher.downloadFile(urlString, outputFile, maximumBytes);
        } finally {
            executor.shutdown();
        }
        return MCEFSha256.sha256(outputFile);
    }

    private static boolean canDownloadInParts(String urlString, long length, long maximumBytes) {
        return length > 0 && length <= maximumBytes && supportsRanges(urlString);
    }

    private static void preallocate(Path outputFile, long length) throws IOException {
        try (RandomAccessFile randomAccessFile = new RandomAccessFile(outputFile.toFile(), "rw")) {
            randomAccessFile.setLength(length);
        }
    }

    private static ExecutorService newPartExecutor(int threads) {
        return Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "mcef-download-part");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static void downloadParts(String urlString, Path outputFile, long length, int threads,
                                      ExecutorService executor, List<Future<?>> futures,
                                      AtomicLong downloaded) throws Exception {
        long partSize = (length + threads - 1) / threads;
        try (FileChannel channel = FileChannel.open(outputFile, StandardOpenOption.WRITE)) {
            submitParts(urlString, length, threads, partSize, channel, executor, futures, downloaded);
            for (Future<?> future : futures) {
                future.get();
            }
        }
    }

    private static void submitParts(String urlString, long length, int threads, long partSize, FileChannel channel,
                                    ExecutorService executor, List<Future<?>> futures, AtomicLong downloaded) {
        for (int index = 0; index < threads; index++) {
            long start = index * partSize;
            long end = Math.min(length - 1, start + partSize - 1);
            if (start > end) {
                break;
            }
            long partStart = start;
            long partEnd = end;
            futures.add(executor.submit(() -> {
                downloadRange(urlString, channel, partStart, partEnd, downloaded, length);
                return null;
            }));
        }
    }

    private static void cancelParts(List<Future<?>> futures, ExecutorService executor) {
        for (Future<?> future : futures) {
            future.cancel(true);
        }
        executor.shutdownNow();
    }

    private static void downloadRange(String urlString, FileChannel channel, long start, long end,
                                      AtomicLong downloaded, long total) throws IOException {
        HttpURLConnection connection = MCEFHttpFetcher.openConnection(urlString, false,
                new MCEFHttpFetcher.RequestOptions(MCEFHttpFetcher.CONNECT_TIMEOUT_MS,
                        MCEFHttpFetcher.READ_TIMEOUT_MS, "GET", Map.of("Range", "bytes=" + start + "-" + end)));
        try {
            int status = connection.getResponseCode();
            if (status != 206) {
                throw new MCEFHttpStatusException(status,
                        "Range request rejected with HTTP " + status + " for " + urlString);
            }
            long position = start;
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                byte[] buffer = new byte[MCEFHttpFetcher.BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    channel.write(ByteBuffer.wrap(buffer, 0, count), position);
                    position += count;
                    long done = downloaded.addAndGet(count);
                    MCEFDownloadListener.INSTANCE.setProgress((float) done / total);
                }
            }
            if (position != end + 1) {
                throw new IOException("Short range response for " + urlString + ": expected "
                        + (end - start + 1) + " bytes, got " + (position - start));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static long contentLength(String urlString) {
        HttpURLConnection connection = null;
        try {
            connection = MCEFHttpFetcher.openConnection(urlString, false,
                    new MCEFHttpFetcher.RequestOptions(MCEFHttpFetcher.CONNECT_TIMEOUT_MS,
                            MCEFHttpFetcher.READ_TIMEOUT_MS, "HEAD", Map.of()));
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return -1L;
            }
            return connection.getContentLengthLong();
        } catch (IOException error) {
            return -1L;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static boolean supportsRanges(String urlString) {
        HttpURLConnection connection = null;
        try {
            connection = MCEFHttpFetcher.openConnection(urlString, false,
                    new MCEFHttpFetcher.RequestOptions(MCEFHttpFetcher.CONNECT_TIMEOUT_MS,
                            MCEFHttpFetcher.READ_TIMEOUT_MS, "HEAD", Map.of()));
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return false;
            }
            String acceptRanges = connection.getHeaderField("Accept-Ranges");
            return acceptRanges != null && acceptRanges.toLowerCase(Locale.ROOT).contains("bytes");
        } catch (IOException error) {
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException error) {
            MCEF.getLogger().debug("Could not delete temporary download file {}", path, error);
        }
    }
}
