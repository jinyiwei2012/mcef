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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/** Validates and writes the java-cef installation integrity manifest. */
final class MCEFInstallManifest {
    private static final int MAX_MANIFEST_BYTES = 16 * 1024 * 1024;

    private MCEFInstallManifest() {
    }

    static boolean validate(Path librariesDirectory, String expectedArchiveHash, MCEFPlatform platform,
                            String javaCefCommitHash) throws IOException {
        Path manifestPath = manifestPath(librariesDirectory, platform);
        if (!isManifestFileWithinSizeLimit(manifestPath)) {
            return false;
        }
        Properties manifest;
        try {
            manifest = MCEFManifestCodec.load(manifestPath);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        if (!MCEFManifestCodec.hasValidHeader(manifest, platform, javaCefCommitHash, expectedArchiveHash)) {
            return false;
        }
        int fileCount = MCEFManifestCodec.parseFileCount(manifest);
        if (!isValidFileCount(manifest, fileCount)) {
            return false;
        }

        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        Set<String> paths = new HashSet<>();
        for (int index = 0; index < fileCount; index++) {
            if (!validateInstalledEntry(manifest, index, normalizedLibrariesDirectory, platform, paths)) {
                return false;
            }
        }
        Path platformDirectory = normalizedLibrariesDirectory.resolve(platform.getNormalizedName()).normalize();
        return MCEFManifestCodec.exactInstalledFileSet(platformDirectory, paths);
    }

    private static boolean isManifestFileWithinSizeLimit(Path manifestPath) throws IOException {
        return Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                && Files.size(manifestPath) <= MAX_MANIFEST_BYTES;
    }

    private static boolean isValidFileCount(Properties manifest, int fileCount) {
        return fileCount > 0 && fileCount <= MCEFManifestCodec.MAX_MANIFEST_FILES
                && MCEFManifestCodec.hasExactManifestIndices(manifest, fileCount);
    }

    private record ManifestEntry(Path relativePath, long length, String hash) {
    }

    private static ManifestEntry parseManifestEntry(Properties manifest, int index, MCEFPlatform platform) {
        String pathText = manifest.getProperty("file." + index + ".path");
        String lengthText = manifest.getProperty("file." + index + ".length");
        String hash = manifest.getProperty("file." + index + ".sha256");
        if (pathText == null || lengthText == null || !MCEFSha256.isSha256(hash)) {
            return null;
        }
        try {
            if (pathText.length() > MCEFManifestCodec.MAX_MANIFEST_PATH_LENGTH) {
                return null;
            }
            MCEFArchiveExtractor.validatePortablePath(pathText, platform.isWindows());
            Path relativePath = MCEFArchiveExtractor.portablePath(pathText).normalize();
            long length = Long.parseLong(lengthText);
            if (length < 0 || relativePath.getNameCount() < 2
                    || !relativePath.getName(0).toString().equals(platform.getNormalizedName())) {
                return null;
            }
            return new ManifestEntry(relativePath, length, hash);
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    private static boolean validateInstalledEntry(Properties manifest, int index, Path librariesDirectory,
                                                  MCEFPlatform platform, Set<String> paths) {
        ManifestEntry entry = parseManifestEntry(manifest, index, platform);
        if (entry == null) {
            return false;
        }
        if (!paths.add(MCEFArchiveExtractor.toPortablePath(entry.relativePath()))) {
            return false;
        }
        Path installedFile = librariesDirectory.resolve(entry.relativePath()).normalize();
        return installedFileMatches(installedFile, librariesDirectory, entry);
    }

    private static boolean installedFileMatches(Path installedFile, Path librariesDirectory, ManifestEntry entry) {
        try {
            if (!installedFile.startsWith(librariesDirectory)) {
                return false;
            }
            rejectSymlinkAncestors(librariesDirectory, installedFile);
            return Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)
                    && Files.size(installedFile) == entry.length()
                    && entry.hash().equals(MCEFSha256.sha256(installedFile));
        } catch (IOException | SecurityException exception) {
            return false;
        }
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
        Properties stamp = MCEFManifestCodec.load(stampPath);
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
        Properties manifest = MCEFManifestCodec.load(manifestPath);
        if (!MCEFManifestCodec.hasValidHeader(manifest, platform, javaCefCommitHash, expectedArchiveHash)) {
            return false;
        }
        return matchesFileStamp(librariesDirectory, platform, manifest, stamp);
    }

    private static boolean matchesFileStamp(Path librariesDirectory, MCEFPlatform platform,
                                            Properties manifest, Properties stamp) {
        int fileCount = MCEFManifestCodec.parseFileCount(manifest);
        if (fileCount <= 0 || fileCount > MCEFManifestCodec.MAX_MANIFEST_FILES
                || !Integer.toString(fileCount).equals(stamp.getProperty("file.count"))) {
            return false;
        }
        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        Path platformDirectory = normalizedLibrariesDirectory.resolve(platform.getNormalizedName());
        for (int index = 0; index < fileCount; index++) {
            if (!matchesStampedEntry(manifest, stamp, index, normalizedLibrariesDirectory, platformDirectory)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesStampedEntry(Properties manifest, Properties stamp, int index,
                                               Path librariesDirectory, Path platformDirectory) {
        String pathText = manifest.getProperty("file." + index + ".path");
        if (pathText == null || !pathText.equals(stamp.getProperty("file." + index + ".path"))) {
            return false;
        }
        try {
            Path installedFile = librariesDirectory.resolve(
                    MCEFArchiveExtractor.portablePath(pathText)).normalize();
            if (!installedFile.startsWith(librariesDirectory) || !installedFile.startsWith(platformDirectory)) {
                return false;
            }
            return metadataMatchesStamp(installedFile, stamp, index);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static boolean metadataMatchesStamp(Path installedFile, Properties stamp, int index) {
        try {
            if (!Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            String size = Long.toString(Files.size(installedFile));
            String mtime = Long.toString(
                    Files.getLastModifiedTime(installedFile, LinkOption.NOFOLLOW_LINKS).toMillis());
            return size.equals(stamp.getProperty("file." + index + ".length"))
                    && mtime.equals(stamp.getProperty("file." + index + ".mtime"));
        } catch (IOException exception) {
            return false;
        }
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
            MCEF.getLogger().warn("Skipping integrity stamp: manifest or platform directory is missing for {}",
                    platform.getNormalizedName());
            return;
        }
        Properties stamp = new Properties();
        stamp.setProperty("manifest.sha256", MCEFSha256.sha256(manifestPath));
        stamp.setProperty("platform.mtime", Long.toString(
                Files.getLastModifiedTime(platformDirectory, LinkOption.NOFOLLOW_LINKS).toMillis()));
        Properties manifest = MCEFManifestCodec.load(manifestPath);
        int fileCount = MCEFManifestCodec.parseFileCount(manifest);
        if (fileCount <= 0 || fileCount > MCEFManifestCodec.MAX_MANIFEST_FILES) {
            MCEF.getLogger().warn("Skipping integrity stamp: invalid manifest file count for {}",
                    platform.getNormalizedName());
            return;
        }
        stamp.setProperty("file.count", Integer.toString(fileCount));
        Path normalizedLibrariesDirectory = librariesDirectory.toAbsolutePath().normalize();
        for (int index = 0; index < fileCount; index++) {
            String pathText = manifest.getProperty("file." + index + ".path");
            if (pathText == null) {
                MCEF.getLogger().warn("Skipping integrity stamp: missing file entry {} for {}",
                        index, platform.getNormalizedName());
                return;
            }
            Path installedFile = normalizedLibrariesDirectory.resolve(
                    MCEFArchiveExtractor.portablePath(pathText)).normalize();
            if (!installedFile.startsWith(normalizedLibrariesDirectory)
                    || !Files.isRegularFile(installedFile, LinkOption.NOFOLLOW_LINKS)) {
                MCEF.getLogger().warn("Skipping integrity stamp: installed file {} is missing", pathText);
                return;
            }
            stamp.setProperty("file." + index + ".path", pathText);
            stamp.setProperty("file." + index + ".length", Long.toString(Files.size(installedFile)));
            stamp.setProperty("file." + index + ".mtime", Long.toString(
                    Files.getLastModifiedTime(installedFile, LinkOption.NOFOLLOW_LINKS).toMillis()));
        }
        stamp.setProperty("verified.at", Long.toString(System.currentTimeMillis()));
        Path stampPath = stampPath(librariesDirectory, platform);
        MCEFAtomicFiles.writeAtomically(stampPath,
                output -> stamp.store(output, "MCEF java-cef fast verification stamp"));
    }

    static Path stampPath(Path librariesDirectory, MCEFPlatform platform) {
        return librariesDirectory.resolve(platform.getNormalizedName() + ".integrity.stamp");
    }

    static void write(Path librariesDirectory, MCEFPlatform platform, String javaCefCommitHash,
                      String archiveHash, List<MCEFInstalledFile> files) throws IOException {
        MCEFManifestCodec.write(manifestPath(librariesDirectory, platform), platform,
                javaCefCommitHash, archiveHash, files);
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
