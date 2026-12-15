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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Validates and writes the java-cef installation integrity manifest. */
final class MCEFInstallManifest {
    private static final String MANIFEST_VERSION = "1";
    private static final int MAX_MANIFEST_BYTES = 16 * 1024 * 1024;
    private static final int MAX_MANIFEST_FILES = 100_000;
    private static final int MAX_MANIFEST_PATH_LENGTH = 4096;
    private static final Pattern MANIFEST_FILE_KEY_PATTERN = Pattern.compile("file\\.(\\d+)\\.(path|length|sha256)");

    private MCEFInstallManifest() {
    }

    static boolean validate(Path librariesDirectory, String expectedArchiveHash, MCEFPlatform platform,
                            String javaCefCommitHash) throws IOException {
        Path manifestPath = manifestPath(librariesDirectory, platform);
        if (!Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (Files.size(manifestPath) > MAX_MANIFEST_BYTES) {
            return false;
        }

        Properties manifest = new Properties();
        try (InputStream input = Files.newInputStream(manifestPath)) {
            manifest.load(input);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (!MANIFEST_VERSION.equals(manifest.getProperty("manifest.version"))
                || !platform.getNormalizedName().equals(manifest.getProperty("platform"))
                || !javaCefCommitHash.equals(manifest.getProperty("java-cef.commit"))) {
            return false;
        }
        String archiveHash = manifest.getProperty("archive.sha256");
        if (!MCEFSha256.isSha256(archiveHash) || (expectedArchiveHash != null && !expectedArchiveHash.equals(archiveHash))) {
            return false;
        }

        int fileCount;
        try {
            fileCount = Integer.parseInt(manifest.getProperty("file.count", "-1"));
        } catch (NumberFormatException exception) {
            return false;
        }
        if (fileCount <= 0 || fileCount > MAX_MANIFEST_FILES || !hasExactManifestIndices(manifest, fileCount)) {
            return false;
        }

        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        Path platformDirectory = normalizedLibrariesDirectory.resolve(platform.getNormalizedName()).normalize();
        Set<String> paths = new HashSet<>();
        for (int index = 0; index < fileCount; index++) {
            String pathText = manifest.getProperty("file." + index + ".path");
            String lengthText = manifest.getProperty("file." + index + ".length");
            String hash = manifest.getProperty("file." + index + ".sha256");
            if (pathText == null || lengthText == null || !MCEFSha256.isSha256(hash)) {
                return false;
            }
            Path relativePath;
            long expectedLength;
            try {
                if (pathText.length() > MAX_MANIFEST_PATH_LENGTH) {
                    return false;
                }
                MCEFArchiveExtractor.validatePortablePath(pathText, platform.isWindows());
                relativePath = MCEFArchiveExtractor.portablePath(pathText).normalize();
                expectedLength = Long.parseLong(lengthText);
            } catch (RuntimeException exception) {
                return false;
            } catch (IOException exception) {
                return false;
            }
            if (expectedLength < 0 || relativePath.getNameCount() < 2
                    || !relativePath.getName(0).toString().equals(platform.getNormalizedName())
                    || !paths.add(MCEFArchiveExtractor.toPortablePath(relativePath))) {
                return false;
            }
            Path installedFile = normalizedLibrariesDirectory.resolve(relativePath).normalize();
            try {
                if (!installedFile.startsWith(normalizedLibrariesDirectory)) {
                    return false;
                }
                rejectSymlinkAncestors(normalizedLibrariesDirectory, installedFile);
                if (!Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(installedFile) != expectedLength
                        || !hash.equals(MCEFSha256.sha256(installedFile))) {
                    return false;
                }
            } catch (IOException | SecurityException exception) {
                return false;
            }
        }
        return exactInstalledFileSet(platformDirectory, paths);
    }

    /**
     * Fast path for repeat launches: if the manifest and the platform directory are unchanged
     * since the last full verification, skip re-hashing every file. A changed manifest or a
     * changed directory mtime falls back to the full validation.
     */
    static boolean validateFast(Path librariesDirectory, String expectedArchiveHash, MCEFPlatform platform,
                                String javaCefCommitHash) throws IOException {
        Path manifestPath = manifestPath(librariesDirectory, platform);
        Path stampPath = stampPath(librariesDirectory, platform);
        if (!Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(stampPath, LinkOption.NOFOLLOW_LINKS)) {
            return validateAndStamp(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash);
        }
        Properties stamp = loadProperties(stampPath);
        if (!MCEFSha256.sha256(manifestPath).equals(stamp.getProperty("manifest.sha256"))) {
            return validateAndStamp(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash);
        }
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        if (!Files.isDirectory(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        long modified = Files.getLastModifiedTime(platformDirectory, LinkOption.NOFOLLOW_LINKS).toMillis();
        if (!Long.toString(modified).equals(stamp.getProperty("platform.mtime"))) {
            return validateAndStamp(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash);
        }
        Properties manifest = loadProperties(manifestPath);
        if (!MANIFEST_VERSION.equals(manifest.getProperty("manifest.version"))
                || !platform.getNormalizedName().equals(manifest.getProperty("platform"))
                || !javaCefCommitHash.equals(manifest.getProperty("java-cef.commit"))) {
            return false;
        }
        String archiveHash = manifest.getProperty("archive.sha256");
        if (!MCEFSha256.isSha256(archiveHash)
                || (expectedArchiveHash != null && !expectedArchiveHash.equals(archiveHash))) {
            return false;
        }
        return matchesFileStamp(librariesDirectory, platform, manifest, stamp);
    }

    private static boolean matchesFileStamp(Path librariesDirectory, MCEFPlatform platform,
                                            Properties manifest, Properties stamp) {
        int fileCount;
        try {
            fileCount = Integer.parseInt(manifest.getProperty("file.count", "-1"));
        } catch (NumberFormatException exception) {
            return false;
        }
        if (fileCount <= 0 || !Integer.toString(fileCount).equals(stamp.getProperty("file.count"))) {
            return false;
        }
        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        for (int index = 0; index < fileCount; index++) {
            String pathText = manifest.getProperty("file." + index + ".path");
            if (pathText == null || !pathText.equals(stamp.getProperty("file." + index + ".path"))) {
                return false;
            }
            Path installedFile;
            try {
                installedFile = normalizedLibrariesDirectory.resolve(
                        MCEFArchiveExtractor.portablePath(pathText)).normalize();
                if (!installedFile.startsWith(normalizedLibrariesDirectory)
                        || !installedFile.startsWith(normalizedLibrariesDirectory.resolve(platform.getNormalizedName()))) {
                    return false;
                }
                if (!Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)
                        || !Long.toString(Files.size(installedFile)).equals(stamp.getProperty("file." + index + ".length"))
                        || !Long.toString(Files.getLastModifiedTime(installedFile, LinkOption.NOFOLLOW_LINKS).toMillis())
                        .equals(stamp.getProperty("file." + index + ".mtime"))) {
                    return false;
                }
            } catch (IOException | RuntimeException exception) {
                return false;
            }
        }
        return true;
    }

    private static boolean validateAndStamp(Path librariesDirectory, String expectedArchiveHash,
                                            MCEFPlatform platform, String javaCefCommitHash) throws IOException {
        if (!validate(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash)) {
            return false;
        }
        writeStamp(librariesDirectory, platform);
        return true;
    }

    static void writeStamp(Path librariesDirectory, MCEFPlatform platform) throws IOException {
        Path manifestPath = manifestPath(librariesDirectory, platform);
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        if (!Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Properties stamp = new Properties();
        stamp.setProperty("manifest.sha256", MCEFSha256.sha256(manifestPath));
        stamp.setProperty("platform.mtime", Long.toString(
                Files.getLastModifiedTime(platformDirectory, LinkOption.NOFOLLOW_LINKS).toMillis()));
        Properties manifest = loadProperties(manifestPath);
        int fileCount;
        try {
            fileCount = Integer.parseInt(manifest.getProperty("file.count", "-1"));
        } catch (NumberFormatException exception) {
            return;
        }
        if (fileCount <= 0 || fileCount > MAX_MANIFEST_FILES) {
            return;
        }
        stamp.setProperty("file.count", Integer.toString(fileCount));
        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        for (int index = 0; index < fileCount; index++) {
            String pathText = manifest.getProperty("file." + index + ".path");
            if (pathText == null) {
                return;
            }
            Path installedFile = normalizedLibrariesDirectory.resolve(
                    MCEFArchiveExtractor.portablePath(pathText)).normalize();
            if (!installedFile.startsWith(normalizedLibrariesDirectory)
                    || !Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            stamp.setProperty("file." + index + ".path", pathText);
            stamp.setProperty("file." + index + ".length", Long.toString(Files.size(installedFile)));
            stamp.setProperty("file." + index + ".mtime", Long.toString(
                    Files.getLastModifiedTime(installedFile, LinkOption.NOFOLLOW_LINKS).toMillis()));
        }
        stamp.setProperty("verified.at", Long.toString(System.currentTimeMillis()));
        Path stampPath = stampPath(librariesDirectory, platform);
        Path temporary = stampPath.resolveSibling(stampPath.getFileName() + ".temp-" + UUID.randomUUID());
        try {
            try (OutputStream output = Files.newOutputStream(temporary)) {
                stamp.store(output, "MCEF java-cef fast verification stamp");
            }
            MCEFDownloader.moveReplacing(temporary, stampPath);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static Path stampPath(Path librariesDirectory, MCEFPlatform platform) {
        return librariesDirectory.resolve(platform.getNormalizedName() + ".integrity.stamp");
    }

    private static Properties loadProperties(Path path) throws IOException {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            properties.load(input);
        }
        return properties;
    }

    static boolean hasExactManifestIndices(Properties manifest, int fileCount) {
        Set<Integer> indices = new HashSet<>();
        for (String key : manifest.stringPropertyNames()) {
            Matcher matcher = MANIFEST_FILE_KEY_PATTERN.matcher(key);
            if (matcher.matches()) {
                try {
                    int index = Integer.parseInt(matcher.group(1));
                    if (index < 0 || index >= fileCount) {
                        return false;
                    }
                    indices.add(index);
                } catch (NumberFormatException exception) {
                    return false;
                }
            } else if (key.startsWith("file.") && !key.equals("file.count")) {
                return false;
            }
        }
        return indices.size() == fileCount;
    }

    static boolean exactInstalledFileSet(Path platformDirectory, Set<String> expectedPaths) {
        if (!Files.isDirectory(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (Stream<Path> paths = Files.walk(platformDirectory)) {
            Set<String> actualPaths = new HashSet<>();
            for (Path path : paths.toList()) {
                if (path.equals(platformDirectory)) {
                    continue;
                }
                if (Files.isSymbolicLink(path) || (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))) {
                    return false;
                }
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    actualPaths.add(MCEFArchiveExtractor.toPortablePath(platformDirectory.getParent().relativize(path)));
                }
            }
            return actualPaths.equals(expectedPaths);
        } catch (IOException | SecurityException exception) {
            return false;
        }
    }

    static void write(Path librariesDirectory, MCEFPlatform platform, String javaCefCommitHash,
                      String archiveHash, List<MCEFInstalledFile> files) throws IOException {
        Properties manifest = new Properties();
        manifest.setProperty("manifest.version", MANIFEST_VERSION);
        manifest.setProperty("platform", platform.getNormalizedName());
        manifest.setProperty("java-cef.commit", javaCefCommitHash);
        manifest.setProperty("archive.sha256", archiveHash);
        manifest.setProperty("file.count", Integer.toString(files.size()));
        for (int index = 0; index < files.size(); index++) {
            MCEFInstalledFile file = files.get(index);
            manifest.setProperty("file." + index + ".path", file.path());
            manifest.setProperty("file." + index + ".length", Long.toString(file.length()));
            manifest.setProperty("file." + index + ".sha256", file.sha256());
        }

        Path manifestPath = manifestPath(librariesDirectory, platform);
        Path temporaryManifest = manifestPath.resolveSibling(manifestPath.getFileName() + ".temp-" + UUID.randomUUID());
        try {
            try (OutputStream output = Files.newOutputStream(temporaryManifest)) {
                manifest.store(output, "MCEF java-cef integrity manifest");
            }
            MCEFDownloader.moveReplacing(temporaryManifest, manifestPath);
        } finally {
            Files.deleteIfExists(temporaryManifest);
        }
    }

    static Path manifestPath(Path librariesDirectory, MCEFPlatform platform) {
        return librariesDirectory.resolve(platform.getNormalizedName() + ".integrity.properties");
    }

    static Path manifestBackupPath(Path librariesDirectory, MCEFPlatform platform) {
        return librariesDirectory.resolve("." + platform.getNormalizedName() + ".integrity.properties.backup");
    }

    static void rejectSymlinkAncestors(Path root, Path target) throws IOException {
        Path current = root;
        Path relative = root.relativize(target);
        for (Path component : relative) {
            current = current.resolve(component);
            if (Files.isSymbolicLink(current)) {
                throw new IOException("Refusing to install through symbolic link: " + current);
            }
        }
    }
}
