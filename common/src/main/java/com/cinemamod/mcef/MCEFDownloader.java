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
import java.io.InputStream;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Downloads, verifies, and installs java-cef builds. */
public class MCEFDownloader {
    private static final String JAVA_CEF_DOWNLOAD_URL =
            "${host}/java-cef-builds/${java-cef-commit}/${platform}.tar.gz";
    private static final String JAVA_CEF_CHECKSUM_DOWNLOAD_URL =
            "${host}/java-cef-builds/${java-cef-commit}/${platform}.tar.gz.sha256";
    private static final String BOOTSTRAP_RESOURCE = "/mcef/bootstrap-hashes.properties";
    private static final ConcurrentHashMap<Path, Object> INSTALL_LOCKS = new ConcurrentHashMap<>();

    private final String host;
    private final String javaCefCommitHash;
    private final MCEFPlatform platform;
    private final boolean allowInsecureChecksumForTests;
    private final InstallFailureInjector failureInjector;
    private final MCEFArchiveExtractor.DownloadLimits downloadLimits;
    private final MCEFSettings settings;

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
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests, failureInjector,
                downloadLimits, null);
    }

    public MCEFDownloader(MCEFSettings settings, String javaCefCommitHash, MCEFPlatform platform) {
        this(settings == null ? null : settings.getDownloadMirror(), javaCefCommitHash, platform, false,
                InstallFailureInjector.NONE, MCEFArchiveExtractor.DownloadLimits.DEFAULT, settings);
    }

    MCEFDownloader(MCEFSettings settings, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests) {
        this(settings == null ? null : settings.getDownloadMirror(), javaCefCommitHash, platform,
                allowInsecureChecksumForTests, InstallFailureInjector.NONE,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT, settings);
    }

    private MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                           boolean allowInsecureChecksumForTests, InstallFailureInjector failureInjector,
                           MCEFArchiveExtractor.DownloadLimits downloadLimits, MCEFSettings settings) {
        this.host = host;
        this.javaCefCommitHash = javaCefCommitHash;
        this.platform = platform;
        this.allowInsecureChecksumForTests = allowInsecureChecksumForTests;
        this.failureInjector = failureInjector;
        this.downloadLimits = downloadLimits;
        this.settings = settings;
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
     *
     * @throws IOException if the desktop installation cannot be verified or installed
     * @throws UnsupportedOperationException if the platform needs the unavailable Android-native backend
     */
    public void ensureJavaCefBuild(boolean skipDownload) throws IOException {
        platform.requireDesktopJcef();
        Path librariesDirectory = resolveLibrariesDirectory();
        Files.createDirectories(librariesDirectory);

        Object installLock = INSTALL_LOCKS.computeIfAbsent(librariesDirectory, ignored -> new Object());
        synchronized (installLock) {
            try (InstallationLock installationLock = acquireInstallationLock(librariesDirectory)) {
                if (!installationLock.isValid()) {
                    throw new IOException("Failed to retain java-cef installation lock");
                }
                recoverInterruptedInstall(librariesDirectory);
                boolean fastVerify = settings == null || settings.isFastVerify();
                if (verifyInstalled(librariesDirectory, null, fastVerify)) {
                    return;
                }
                if (skipDownload) {
                    throw new IOException("skip-download is enabled, but the installed java-cef build is missing "
                            + "or does not have a valid integrity manifest. Disable skip-download once to create "
                            + "a verified installation; do not generate a manifest from arbitrary copied files");
                }

                if (tryInstallFromLocalArchive(librariesDirectory)) {
                    return;
                }

                List<MCEFDownloadSource> sources = sources();
                if (sources.isEmpty()) {
                    throw new IOException("No java-cef download sources are configured");
                }
                List<String> failures = new ArrayList<>();
                for (MCEFDownloadSource source : sources) {
                    try {
                        MCEFDownloadListener.INSTANCE.setTask("Checking " + source.name());
                        String expectedArchiveHash = MCEFHttpFetcher.retryTransient(
                                () -> MCEFHttpFetcher.downloadChecksum(
                                        source.checksumUrl(javaCefCommitHash, platform),
                                        allowInsecureChecksumForTests));
                        if (verifyInstalled(librariesDirectory, expectedArchiveHash, fastVerify)) {
                            return;
                        }
                        long probeBytes = settings == null ? 1_048_576L : settings.getProbeBytes();
                        int probeTimeoutMs = settings == null ? 10_000 : settings.getProbeTimeoutMs();
                        if (!MCEFHttpFetcher.probe(source.archiveUrl(javaCefCommitHash, platform),
                                probeBytes, probeTimeoutMs)) {
                            failures.add(source.name() + ": probe failed");
                            MCEF.getLogger().warn("java-cef source {} did not pass the probe, trying next source",
                                    source.name());
                            continue;
                        }
                        int threads = settings == null ? 1 : settings.getDownloadThreads();
                        installVerifiedBuild(librariesDirectory, expectedArchiveHash,
                                source.archiveUrl(javaCefCommitHash, platform), threads);
                        return;
                    } catch (IOException error) {
                        failures.add(source.name() + ": " + error.getMessage());
                        MCEF.getLogger().warn("java-cef source {} failed", source.name(), error);
                    }
                }
                throw new IOException("Unable to install java-cef from any source: "
                        + String.join("; ", failures));
            }
        }
    }

    private static Path resolveLibrariesDirectory() throws IOException {
        try {
            String configuredPath = System.getProperty("mcef.libraries.path");
            return (configuredPath == null ? MCEFPaths.librariesDirectory() : Path.of(configuredPath))
                    .toAbsolutePath().normalize();
        } catch (InvalidPathException | NullPointerException exception) {
            throw new IOException("Invalid mcef.libraries.path", exception);
        }
    }

    private boolean verifyInstalled(Path librariesDirectory, String expectedArchiveHash, boolean fastVerify)
            throws IOException {
        return fastVerify
                ? MCEFInstallManifest.validateFast(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash)
                : MCEFInstallManifest.validate(librariesDirectory, expectedArchiveHash, platform, javaCefCommitHash);
    }

    private List<MCEFDownloadSource> sources() {
        List<MCEFDownloadSource> sources = new ArrayList<>();
        if (settings == null) {
            if (host != null) {
                sources.add(new MCEFDownloadSource("configured", host, false));
            }
            return sources;
        }
        if (settings.getFallbackMirror() != null) {
            sources.add(new MCEFDownloadSource("R2", settings.getFallbackMirror(), false));
        }
        if (settings.getDownloadMirror() != null) {
            sources.add(new MCEFDownloadSource("mirror", settings.getDownloadMirror(), false));
        }
        if (settings.isAllowOfficialFallback()) {
            sources.add(new MCEFDownloadSource("official", settings.getOfficialMirror(), true));
        }
        return sources;
    }

    private boolean tryInstallFromLocalArchive(Path librariesDirectory) throws IOException {
        String expectedHash = loadBootstrapHash();
        if (expectedHash == null) {
            return false;
        }
        Path archive = librariesDirectory.resolve(platform.getNormalizedName() + ".tar.gz");
        if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        String actualHash = MCEFSha256.sha256(archive);
        if (!expectedHash.equalsIgnoreCase(actualHash)) {
            MCEF.getLogger().warn("Local java-cef archive hash mismatch: expected {}, got {}",
                    expectedHash, actualHash);
            return false;
        }
        MCEFDownloadListener.INSTANCE.setTask("Installing local java-cef archive");
        installFromArchive(librariesDirectory, archive, expectedHash, false);
        return true;
    }

    private String loadBootstrapHash() {
        Properties properties = new Properties();
        try (InputStream input = MCEFDownloader.class.getResourceAsStream(BOOTSTRAP_RESOURCE)) {
            if (input == null) {
                return null;
            }
            properties.load(input);
        } catch (IOException error) {
            MCEF.getLogger().warn("Could not read bootstrap java-cef hashes", error);
            return null;
        }
        String key = javaCefCommitHash + "." + platform.getNormalizedName() + ".sha256";
        String value = properties.getProperty(key);
        return value == null ? null : value.trim();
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
        installVerifiedBuild(librariesDirectory, expectedArchiveHash, getJavaCefDownloadUrl(), 1);
    }

    private void installVerifiedBuild(Path librariesDirectory, String expectedArchiveHash,
                                      String archiveUrl, int threads) throws IOException {
        String platformName = platform.getNormalizedName();
        Path archive = librariesDirectory.resolve("." + platformName + "-" + UUID.randomUUID() + ".tar.gz");
        try {
            MCEFDownloadListener.INSTANCE.setTask("Downloading Chromium Embedded Framework");
            String actualArchiveHash = MCEFHttpFetcher.retryTransient(() -> threads > 1
                    ? MCEFHttpFetcher.downloadFileMulti(archiveUrl, archive,
                            downloadLimits.maxArchiveBytes(), threads)
                    : MCEFHttpFetcher.downloadFile(archiveUrl, archive, downloadLimits.maxArchiveBytes()));
            if (!expectedArchiveHash.equalsIgnoreCase(actualArchiveHash)) {
                throw new IOException("Downloaded java-cef archive SHA-256 mismatch: expected "
                        + expectedArchiveHash + ", got " + actualArchiveHash);
            }
            installFromArchive(librariesDirectory, archive, expectedArchiveHash, true);
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private void installFromArchive(Path librariesDirectory, Path archive, String expectedArchiveHash,
                                    boolean deleteAfter) throws IOException {
        String platformName = platform.getNormalizedName();
        Path stagingDirectory = librariesDirectory.resolve("." + platformName + "-staging-" + UUID.randomUUID());
        IOException failure = null;
        try {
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
                if (deleteAfter) {
                    Files.deleteIfExists(archive);
                }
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
            MCEFInstallManifest.writeStamp(librariesDirectory, platform);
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
