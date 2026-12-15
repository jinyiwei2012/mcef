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
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Extracts java-cef tar.gz archives after validating every entry path. */
final class MCEFArchiveExtractor {
    private static final int BUFFER_SIZE = 8192;
    private static final long MAX_ARCHIVE_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MAX_EXTRACTED_BYTES = 4L * 1024 * 1024 * 1024;
    private static final int MAX_ARCHIVE_ENTRIES = 100_000;
    private static final Pattern WINDOWS_DRIVE_PATTERN = Pattern.compile("^[A-Za-z]:.*");
    private static final Pattern WINDOWS_RESERVED_PATTERN = Pattern.compile("(?:COM|LPT)[1-9]");
    private static final Set<String> WINDOWS_RESERVED_NAMES = Set.of(
            "CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$");

    private MCEFArchiveExtractor() {
    }

    static List<MCEFInstalledFile> extractTarGz(Path archive, Path stagingDirectory) throws IOException {
        return extractTarGz(archive, stagingDirectory, null, false, DownloadLimits.DEFAULT);
    }

    static List<MCEFInstalledFile> extractTarGz(
            Path archive, Path stagingDirectory, String expectedPlatform, boolean windowsPlatform,
            DownloadLimits limits) throws IOException {
        if (Files.size(archive) > limits.maxArchiveBytes()) {
            throw new IOException("java-cef archive exceeds " + limits.maxArchiveBytes() + " bytes");
        }
        MCEFDownloadListener.INSTANCE.setTask("Extracting");
        Files.createDirectory(stagingDirectory);
        Path normalizedStagingDirectory = stagingDirectory.toAbsolutePath().normalize();
        ExtractionState state = new ExtractionState(expectedPlatform, windowsPlatform, limits);

        try (InputStream fileInput = Files.newInputStream(archive);
             GzipCompressorInputStream gzipInput = new GzipCompressorInputStream(fileInput);
             TarArchiveInputStream tarInput = new TarArchiveInputStream(gzipInput)) {
            TarArchiveEntry entry;
            while ((entry = tarInput.getNextTarEntry()) != null) {
                extractEntry(tarInput, entry, normalizedStagingDirectory, state);
            }
        }
        if (state.files.isEmpty()) {
            throw new IOException("java-cef archive contains no regular files");
        }
        state.files.sort(Comparator.comparing(MCEFInstalledFile::path));
        return state.files;
    }

    private static void extractEntry(TarArchiveInputStream tarInput, TarArchiveEntry entry,
                                     Path stagingDirectory, ExtractionState state) throws IOException {
        if (++state.entryCount > state.limits.maxEntries()) {
            throw new IOException("java-cef archive exceeds " + state.limits.maxEntries() + " entries");
        }
        Path relativePath = normalizedEntryPath(entry, state);
        Path outputPath = resolveOutputPath(stagingDirectory, relativePath, entry.getName());
        validateEntryTypeAndPathCollisions(entry, relativePath, state);
        if (entry.isDirectory()) {
            Files.createDirectories(outputPath);
            return;
        }
        extractFile(tarInput, entry, outputPath, relativePath, state);
    }

    private static Path normalizedEntryPath(TarArchiveEntry entry, ExtractionState state) throws IOException {
        String entryName = entry.getName();
        String pathText = entry.isDirectory() && entryName.endsWith("/")
                ? entryName.substring(0, entryName.length() - 1) : entryName;
        validatePortablePath(pathText, state.windowsPlatform);
        Path relativePath;
        try {
            relativePath = Path.of(pathText).normalize();
        } catch (InvalidPathException exception) {
            throw new IOException("Invalid path in java-cef archive: " + entryName, exception);
        }
        if (relativePath.isAbsolute() || relativePath.getNameCount() == 0
                || relativePath.startsWith("..")) {
            throw new IOException("Unsafe path in java-cef archive: " + entryName);
        }
        if (state.expectedPlatform != null
                && !relativePath.getName(0).toString().equals(state.expectedPlatform)) {
            throw new IOException("Archive entry is outside expected platform directory: " + entryName);
        }
        return relativePath;
    }

    private static Path resolveOutputPath(Path stagingDirectory, Path relativePath, String entryName)
            throws IOException {
        Path outputPath = stagingDirectory.resolve(relativePath).normalize();
        if (!outputPath.startsWith(stagingDirectory)) {
            throw new IOException("Archive entry escapes staging directory: " + entryName);
        }
        return outputPath;
    }

    private static void validateEntryTypeAndPathCollisions(TarArchiveEntry entry, Path relativePath,
                                                           ExtractionState state) throws IOException {
        if (entry.isSymbolicLink() || entry.isLink()) {
            throw new IOException("Links are not allowed in java-cef archive: " + entry.getName());
        }
        String portablePath = toPortablePath(relativePath);
        if (!state.extractedPaths.add(portablePath)) {
            throw new IOException("Duplicate entry in java-cef archive: " + entry.getName());
        }
        if (state.windowsPlatform && !state.caseFoldedPaths.add(portablePath.toLowerCase(Locale.ROOT))) {
            throw new IOException("Case-colliding entry in java-cef archive: " + entry.getName());
        }
    }

    private static void extractFile(TarArchiveInputStream tarInput, TarArchiveEntry entry, Path outputPath,
                                    Path relativePath, ExtractionState state) throws IOException {
        if (!entry.isFile()) {
            throw new IOException("Unsupported entry in java-cef archive: " + entry.getName());
        }
        if (entry.getSize() < 0 || entry.getSize() > state.limits.maxFileBytes()
                || state.totalBytes > state.limits.maxTotalBytes() - entry.getSize()) {
            throw new IOException("java-cef archive exceeds extraction size limits at " + entry.getName());
        }
        state.totalBytes += entry.getSize();
        Files.createDirectories(outputPath.getParent());
        MessageDigest digest = MCEFSha256.newDigest();
        long length = 0;
        try (OutputStream output = new BufferedOutputStream(Files.newOutputStream(outputPath))) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int count;
            while ((count = tarInput.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                digest.update(buffer, 0, count);
                length += count;
            }
        }
        if (length != entry.getSize()) {
            throw new IOException("Truncated archive entry " + entry.getName() + ": expected "
                    + entry.getSize() + " bytes, extracted " + length);
        }
        state.files.add(new MCEFInstalledFile(toPortablePath(relativePath), length,
                MCEFSha256.toHex(digest.digest())));
    }

    private static final class ExtractionState {
        private final String expectedPlatform;
        private final boolean windowsPlatform;
        private final DownloadLimits limits;
        private final List<MCEFInstalledFile> files = new ArrayList<>();
        private final Set<String> extractedPaths = new HashSet<>();
        private final Set<String> caseFoldedPaths = new HashSet<>();
        private long totalBytes;
        private int entryCount;

        private ExtractionState(String expectedPlatform, boolean windowsPlatform, DownloadLimits limits) {
            this.expectedPlatform = expectedPlatform;
            this.windowsPlatform = windowsPlatform;
            this.limits = limits;
        }
    }

    record DownloadLimits(long maxArchiveBytes, long maxFileBytes, long maxTotalBytes, int maxEntries) {
        static final DownloadLimits DEFAULT = new DownloadLimits(
                MAX_ARCHIVE_BYTES, MAX_FILE_BYTES, MAX_EXTRACTED_BYTES, MAX_ARCHIVE_ENTRIES);
    }

    static void validatePortablePath(String path, boolean windowsPlatform) throws IOException {
        if (isUnsafePortablePath(path)) {
            throw new IOException("Unsafe path in java-cef archive: " + path);
        }
        for (String component : path.split("/", -1)) {
            validatePathComponent(path, component, windowsPlatform);
        }
    }

    private static boolean isUnsafePortablePath(String path) {
        return path == null || path.isEmpty() || path.startsWith("/") || path.startsWith("\\")
                || path.startsWith("//") || path.contains("\\") || WINDOWS_DRIVE_PATTERN.matcher(path).matches();
    }

    private static void validatePathComponent(String path, String component, boolean windowsPlatform)
            throws IOException {
        if (component.isEmpty() || component.equals(".") || component.equals("..")) {
            throw new IOException("Unsafe path in java-cef archive: " + path);
        }
        if (windowsPlatform && isInvalidWindowsComponent(component)) {
            throw new IOException("Windows-invalid path in java-cef archive: " + path);
        }
    }

    private static boolean isInvalidWindowsComponent(String component) {
        return component.matches(".*[<>:\"|?*].*") || component.endsWith(".") || component.endsWith(" ")
                || isWindowsReservedDeviceName(component);
    }

    private static boolean isWindowsReservedDeviceName(String component) {
        int dot = component.indexOf('.');
        String base = (dot >= 0 ? component.substring(0, dot) : component).trim();
        if (base.isEmpty()) {
            return false;
        }
        String upper = base.toUpperCase(Locale.ROOT);
        return WINDOWS_RESERVED_NAMES.contains(upper) || WINDOWS_RESERVED_PATTERN.matcher(upper).matches();
    }

    static String toPortablePath(Path path) {
        return path.toString().replace('\\', '/');
    }

    static Path portablePath(String path) {
        return Path.of(path.replace('/', File.separatorChar));
    }
}
