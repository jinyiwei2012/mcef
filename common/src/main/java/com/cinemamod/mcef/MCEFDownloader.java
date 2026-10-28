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

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Downloads, verifies, and installs java-cef builds. */
public class MCEFDownloader {
    private static final String JAVA_CEF_DOWNLOAD_URL =
            "${host}/java-cef-builds/${java-cef-commit}/${platform}.tar.gz";
    private static final String JAVA_CEF_CHECKSUM_DOWNLOAD_URL =
            "${host}/java-cef-builds/${java-cef-commit}/${platform}.tar.gz.sha256";
    private static final ConcurrentHashMap<Path, Object> INSTALL_LOCKS = new ConcurrentHashMap<>();

    private final String host;
    private final String javaCefCommitHash;
    private final MCEFPlatform platform;
    private final boolean allowInsecureChecksumForTests;
    private final InstallFailureInjector failureInjector;
    private final MCEFArchiveExtractor.DownloadLimits downloadLimits;

    public MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform) {
        this(host, javaCefCommitHash, platform, false, InstallFailureInjector.NONE,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(
            String host, String javaCefCommitHash, MCEFPlatform platform, boolean allowInsecureChecksumForTests) {
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests, InstallFailureInjector.NONE,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests, InstallFailureInjector failureInjector) {
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests, failureInjector,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests, InstallFailureInjector failureInjector,
                   MCEFArchiveExtractor.DownloadLimits downloadLimits) {
        this.host = host;
        this.javaCefCommitHash = javaCefCommitHash;
        this.platform = platform;
        this.allowInsecureChecksumForTests = allowInsecureChecksumForTests;
        this.failureInjector = failureInjector;
        this.downloadLimits = downloadLimits;
    }

    public String getHost() {
        return host;
    }

    public String getJavaCefDownloadUrl() {
        return formatURL(JAVA_CEF_DOWNLOAD_URL);
    }

    public String getJavaCefChecksumDownloadUrl() {
        return formatURL(JAVA_CEF_CHECKSUM_DOWNLOAD_URL);
    }

    private String formatURL(String url) {
        return url.replace("${host}", host)
                .replace("${java-cef-commit}", javaCefCommitHash)
                .replace("${platform}", platform.getNormalizedName());
    }

    /**
     * Ensures that the installed java-cef build has a valid integrity manifest. A skip-download
     * installation must already have a valid manifest; unverified manual files are not accepted.
     */
    public void ensureJavaCefBuild(boolean skipDownload) throws IOException {
        Path librariesDirectory;
        try {
            String configuredPath = System.getProperty("mcef.libraries.path");
            librariesDirectory = (configuredPath == null ? MCEFPaths.librariesDirectory() : Path.of(configuredPath))
                    .toAbsolutePath().normalize();
        } catch (InvalidPathException | NullPointerException exception) {
            throw new IOException("Invalid mcef.libraries.path", exception);
        }
        Files.createDirectories(librariesDirectory);

        Object installLock = INSTALL_LOCKS.computeIfAbsent(librariesDirectory, ignored -> new Object());
        synchronized (installLock) {
            try (InstallationLock installationLock = acquireInstallationLock(librariesDirectory)) {
                if (!installationLock.isValid()) {
                    throw new IOException("Failed to retain java-cef installation lock");
                }
                recoverInterruptedInstall(librariesDirectory);
                if (skipDownload) {
                    if (!MCEFInstallManifest.validate(librariesDirectory, null, platform, javaCefCommitHash)) {
                        throw new IOException("skip-download is enabled, but the installed java-cef build is missing "
                                + "or does not have a valid integrity manifest. Disable skip-download once to create "
                                + "a verified installation; do not generate a manifest from arbitrary copied files");
                    }
                    return;
                }

                MCEFDownloadListener.INSTANCE.setTask("Downloading Checksum");
                if (MCEFInstallManifest.validate(librariesDirectory, null, platform, javaCefCommitHash)) {
                    return;
                }
                String expectedArchiveHash = MCEFHttpFetcher.retryTransient(
                        () -> MCEFHttpFetcher.downloadChecksum(getJavaCefChecksumDownloadUrl(),
                                allowInsecureChecksumForTests));
                if (MCEFInstallManifest.validate(librariesDirectory, expectedArchiveHash, platform,
                        javaCefCommitHash)) {
                    return;
                }

                installVerifiedBuild(librariesDirectory, expectedArchiveHash);
            }
        }
    }

    private InstallationLock acquireInstallationLock(Path librariesDirectory) throws IOException {
        Path lockPath = librariesDirectory.resolve("." + platform.getNormalizedName() + ".install.lock");
        if (Files.isSymbolicLink(lockPath)) {
            throw new IOException("Refusing symbolic-link installation lock: " + lockPath);
        }
        FileChannel channel = FileChannel.open(
                lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            if (!Files.isRegularFile(lockPath, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Installation lock is not a regular file: " + lockPath);
            }
            FileLock lock;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException exception) {
                throw new IOException("Another java-cef installation is already in progress for "
                        + platform.getNormalizedName(), exception);
            }
            if (lock == null) {
                throw new IOException("Another java-cef installation is already in progress for "
                        + platform.getNormalizedName());
            }
            return new InstallationLock(channel, lock);
        } catch (IOException | RuntimeException exception) {
            channel.close();
            throw exception;
        }
    }

    private void installVerifiedBuild(Path librariesDirectory, String expectedArchiveHash) throws IOException {
        String platformName = platform.getNormalizedName();
        Path archive = librariesDirectory.resolve("." + platformName + "-" + UUID.randomUUID() + ".tar.gz");
        Path stagingDirectory = librariesDirectory.resolve("." + platformName + "-staging-" + UUID.randomUUID());

        IOException failure = null;
        try {
            MCEFDownloadListener.INSTANCE.setTask("Downloading Chromium Embedded Framework");
            String actualArchiveHash = MCEFHttpFetcher.retryTransient(
                    () -> MCEFHttpFetcher.downloadFile(getJavaCefDownloadUrl(), archive,
                            downloadLimits.maxArchiveBytes()));
            if (!expectedArchiveHash.equals(actualArchiveHash)) {
                throw new IOException("Downloaded java-cef archive SHA-256 mismatch: expected "
                        + expectedArchiveHash + ", got " + actualArchiveHash);
            }

            List<MCEFInstalledFile> extractedFiles = MCEFArchiveExtractor.extractTarGz(archive, stagingDirectory,
                    platformName, platform.isWindows(), downloadLimits);
            Path stagedPlatformDirectory = stagingDirectory.resolve(platformName);
            if (!Files.isDirectory(stagedPlatformDirectory, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("java-cef archive does not contain the expected " + platformName + " directory");
            }

            publishInstallation(librariesDirectory, stagedPlatformDirectory, expectedArchiveHash, extractedFiles);
            MCEFDownloadListener.INSTANCE.setProgress(1.0f);
        } catch (IOException exception) {
            failure = exception;
            throw exception;
        } finally {
            try {
                Files.deleteIfExists(archive);
                deleteStagingDirectory(librariesDirectory, stagingDirectory);
            } catch (IOException cleanupException) {
                if (failure != null) {
                    failure.addSuppressed(cleanupException);
                } else {
                    throw cleanupException;
                }
            }
        }
    }

    private void publishInstallation(Path librariesDirectory, Path stagedPlatformDirectory,
                                     String archiveHash, List<MCEFInstalledFile> files) throws IOException {
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        Path backupDirectory = backupPath(librariesDirectory);
        Path manifest = MCEFInstallManifest.manifestPath(librariesDirectory, platform);
        Path manifestBackup = MCEFInstallManifest.manifestBackupPath(librariesDirectory, platform);
        boolean oldPlatformBackedUp = false;
        boolean oldManifestBackedUp = false;
        boolean newPlatformPublished = false;
        IOException failure = null;
        try {
            deleteOwnedTree(librariesDirectory, backupDirectory, backupDirectory.getFileName().toString());
            Files.deleteIfExists(manifestBackup);
            if (Files.exists(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
                MCEFInstallManifest.rejectSymlinkAncestors(librariesDirectory, platformDirectory);
                moveReplacing(platformDirectory, backupDirectory);
                oldPlatformBackedUp = true;
            }
            if (Files.exists(manifest, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Existing integrity manifest is not a regular file: " + manifest);
                }
                moveReplacing(manifest, manifestBackup);
                oldManifestBackedUp = true;
            }
            failureInjector.beforePlatformPublish();
            moveReplacing(stagedPlatformDirectory, platformDirectory);
            newPlatformPublished = true;
            failureInjector.beforeManifestCommit();
            MCEFInstallManifest.write(librariesDirectory, platform, javaCefCommitHash, archiveHash, files);
            Files.deleteIfExists(manifestBackup);
            deleteOwnedTree(librariesDirectory, backupDirectory, backupDirectory.getFileName().toString());
        } catch (IOException exception) {
            failure = exception;
            rollbackInstallation(librariesDirectory, platformDirectory, backupDirectory, manifest,
                    manifestBackup, oldPlatformBackedUp, oldManifestBackedUp, newPlatformPublished, exception);
            throw exception;
        } finally {
            if (failure == null) {
                Files.deleteIfExists(manifestBackup);
            }
        }
    }

    private static void rollbackInstallation(Path librariesDirectory, Path platformDirectory, Path backupDirectory,
                                             Path manifest, Path manifestBackup, boolean oldPlatformBackedUp,
                                             boolean oldManifestBackedUp, boolean newPlatformPublished,
        IOException originalFailure) {
        try {
            if (newPlatformPublished) {
                deleteOwnedTree(librariesDirectory, platformDirectory, platformDirectory.getFileName().toString());
            }
            if (oldPlatformBackedUp && Files.exists(backupDirectory, LinkOption.NOFOLLOW_LINKS)) {
                moveReplacing(backupDirectory, platformDirectory);
            }
            if (oldManifestBackedUp && Files.exists(manifestBackup, LinkOption.NOFOLLOW_LINKS)) {
                Files.deleteIfExists(manifest);
                moveReplacing(manifestBackup, manifest);
            }
        } catch (IOException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }

    private void recoverInterruptedInstall(Path librariesDirectory) throws IOException {
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        Path backupDirectory = backupPath(librariesDirectory);
        Path manifest = MCEFInstallManifest.manifestPath(librariesDirectory, platform);
        Path manifestBackup = MCEFInstallManifest.manifestBackupPath(librariesDirectory, platform);
        if (MCEFInstallManifest.validate(librariesDirectory, null, platform, javaCefCommitHash)) {
            Files.deleteIfExists(manifestBackup);
            deleteOwnedTree(librariesDirectory, backupDirectory, backupDirectory.getFileName().toString());
            return;
        }
        if (Files.exists(backupDirectory, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
                deleteOwnedTree(librariesDirectory, platformDirectory, platformDirectory.getFileName().toString());
            }
            moveReplacing(backupDirectory, platformDirectory);
        }
        if (Files.exists(manifestBackup, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(manifest);
            moveReplacing(manifestBackup, manifest);
        }
    }

    private Path backupPath(Path librariesDirectory) {
        return librariesDirectory.resolve("." + platform.getNormalizedName() + "-backup");
    }

    static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteStagingDirectory(Path librariesDirectory, Path stagingDirectory) throws IOException {
        Path root = librariesDirectory.toAbsolutePath().normalize();
        Path staging = stagingDirectory.toAbsolutePath().normalize();
        if (!staging.startsWith(root) || staging.getParent() == null || !staging.getParent().equals(root)
                || !staging.getFileName().toString().contains("-staging-")) {
            throw new IOException("Refusing to delete unexpected staging directory: " + staging);
        }
        deleteTree(staging);
    }

    private static void deleteOwnedTree(Path librariesDirectory, Path target, String expectedFileName)
            throws IOException {
        Path root = librariesDirectory.toAbsolutePath().normalize();
        Path normalizedTarget = target.toAbsolutePath().normalize();
        if (!normalizedTarget.getParent().equals(root)
                || !normalizedTarget.getFileName().toString().equals(expectedFileName)) {
            throw new IOException("Refusing to delete unexpected path: " + normalizedTarget);
        }
        deleteTree(normalizedTarget);
    }

    /** Deletes a file, directory or tree. Symbolic links are removed themselves, never followed. */
    private static void deleteTree(Path target) throws IOException {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        if (Files.isSymbolicLink(target)) {
            Files.delete(target);
            return;
        }
        try (Stream<Path> paths = Files.walk(target)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    interface InstallFailureInjector {
        InstallFailureInjector NONE = new InstallFailureInjector() {};

        default void beforePlatformPublish() throws IOException {}

        default void beforeManifestCommit() throws IOException {}
    }

    private static final class InstallationLock implements AutoCloseable {
        private final FileChannel channel;
        private final FileLock lock;

        private InstallationLock(FileChannel channel, FileLock lock) {
            this.channel = channel;
            this.lock = lock;
        }

        private boolean isValid() {
            return channel.isOpen() && lock.isValid();
        }

        @Override
        public void close() throws IOException {
            try {
                lock.release();
            } finally {
                channel.close();
            }
        }
    }
}
