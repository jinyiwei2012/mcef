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
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Downloads, verifies, and installs java-cef builds. */
public class MCEFDownloader {
    private static final String BOOTSTRAP_RESOURCE = "/mcef/bootstrap-hashes.properties";
    private static final ConcurrentHashMap<Path, Object> INSTALL_LOCKS = new ConcurrentHashMap<>();

    private final String host;
    private final String javaCefCommitHash;
    private final MCEFPlatform platform;
    private final boolean allowInsecureChecksumForTests;
    private final MCEFInstallTransaction.FailureInjector failureInjector;
    private final MCEFArchiveExtractor.DownloadLimits downloadLimits;
    private final MCEFSettings settings;

    public MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform) {
        this(host, javaCefCommitHash, platform, false, MCEFInstallTransaction.FailureInjector.NONE,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(
            String host, String javaCefCommitHash, MCEFPlatform platform, boolean allowInsecureChecksumForTests) {
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests,
                MCEFInstallTransaction.FailureInjector.NONE, MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests, MCEFInstallTransaction.FailureInjector failureInjector) {
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests, failureInjector,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT);
    }

    MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests, MCEFInstallTransaction.FailureInjector failureInjector,
                   MCEFArchiveExtractor.DownloadLimits downloadLimits) {
        this(host, javaCefCommitHash, platform, allowInsecureChecksumForTests, failureInjector,
                downloadLimits, null);
    }

    public MCEFDownloader(MCEFSettings settings, String javaCefCommitHash, MCEFPlatform platform) {
        this(settings == null ? null : settings.getDownloadMirror(), javaCefCommitHash, platform, false,
                MCEFInstallTransaction.FailureInjector.NONE, MCEFArchiveExtractor.DownloadLimits.DEFAULT, settings);
    }

    MCEFDownloader(MCEFSettings settings, String javaCefCommitHash, MCEFPlatform platform,
                   boolean allowInsecureChecksumForTests) {
        this(settings == null ? null : settings.getDownloadMirror(), javaCefCommitHash, platform,
                allowInsecureChecksumForTests, MCEFInstallTransaction.FailureInjector.NONE,
                MCEFArchiveExtractor.DownloadLimits.DEFAULT, settings);
    }

    private MCEFDownloader(String host, String javaCefCommitHash, MCEFPlatform platform,
                           boolean allowInsecureChecksumForTests,
                           MCEFInstallTransaction.FailureInjector failureInjector,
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

        MCEFInstallTransaction transaction = new MCEFInstallTransaction(
                librariesDirectory, platform, javaCefCommitHash, failureInjector);
        Object installLock = INSTALL_LOCKS.computeIfAbsent(librariesDirectory, ignored -> new Object());
        synchronized (installLock) {
            try (MCEFInstallLock installationLock = MCEFInstallLock.acquire(librariesDirectory, platform)) {
                if (!installationLock.isValid()) {
                    throw new IOException("Failed to retain java-cef installation lock");
                }
                ensureBuildLocked(transaction, librariesDirectory, skipDownload);
            }
        }
    }

    private void ensureBuildLocked(MCEFInstallTransaction transaction, Path librariesDirectory, boolean skipDownload)
            throws IOException {
        transaction.recoverInterruptedInstall();
        boolean fastVerify = settings == null || settings.isFastVerify();
        if (verifyInstalled(librariesDirectory, null, fastVerify)) {
            return;
        }
        if (skipDownload) {
            throw new IOException("skip-download is enabled, but the installed java-cef build is missing "
                    + "or does not have a valid integrity manifest. Disable skip-download once to create "
                    + "a verified installation; do not generate a manifest from arbitrary copied files");
        }
        if (tryInstallFromLocalArchive(transaction, librariesDirectory)) {
            return;
        }
        installFromSources(transaction, librariesDirectory, fastVerify);
    }

    private void installFromSources(MCEFInstallTransaction transaction, Path librariesDirectory,
                                    boolean fastVerify) throws IOException {
        List<MCEFDownloadSource> sources = sources();
        if (sources.isEmpty()) {
            throw new IOException("No java-cef download sources are configured");
        }
        List<String> failures = new ArrayList<>();
        for (MCEFDownloadSource source : sources) {
            try {
                if (tryInstallFromSource(transaction, librariesDirectory, fastVerify, source)) {
                    return;
                }
            } catch (IOException error) {
                failures.add(source.name() + ": " + error.getMessage());
                MCEF.getLogger().warn("java-cef source {} failed", source.name(), error);
            }
        }
        throw new IOException("Unable to install java-cef from any source: " + String.join("; ", failures));
    }

    private boolean tryInstallFromSource(MCEFInstallTransaction transaction, Path librariesDirectory,
                                         boolean fastVerify, MCEFDownloadSource source) throws IOException {
        MCEFDownloadListener.INSTANCE.setTask("Checking " + source.name());
        String expectedArchiveHash = MCEFHttpFetcher.retryTransient(
                () -> MCEFHttpFetcher.downloadChecksum(
                        source.checksumUrl(javaCefCommitHash, platform),
                        allowInsecureChecksumForTests));
        if (verifyInstalled(librariesDirectory, expectedArchiveHash, fastVerify)) {
            return true;
        }
        if (!probeSource(source)) {
            MCEF.getLogger().warn("java-cef source {} did not pass the probe, trying next source", source.name());
            throw new IOException("probe failed");
        }
        int threads = settings == null ? 1 : settings.getDownloadThreads();
        installVerifiedBuild(transaction, librariesDirectory, expectedArchiveHash,
                source.archiveUrl(javaCefCommitHash, platform), threads);
        return true;
    }

    private boolean probeSource(MCEFDownloadSource source) {
        long probeBytes = settings == null ? 1_048_576L : settings.getProbeBytes();
        int probeTimeoutMs = settings == null ? 10_000 : settings.getProbeTimeoutMs();
        return MCEFHttpRangeDownload.probe(source.archiveUrl(javaCefCommitHash, platform),
                probeBytes, probeTimeoutMs);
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
            sources.add(new MCEFDownloadSource("fallback", settings.getFallbackMirror(), false));
        }
        if (settings.getDownloadMirror() != null) {
            sources.add(new MCEFDownloadSource("download", settings.getDownloadMirror(), false));
        }
        if (settings.isAllowOfficialFallback()) {
            sources.add(new MCEFDownloadSource("official", settings.getOfficialMirror(), true));
        }
        return sources;
    }

    private boolean tryInstallFromLocalArchive(MCEFInstallTransaction transaction, Path librariesDirectory)
            throws IOException {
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
        installFromArchive(transaction, librariesDirectory, archive, expectedHash, false);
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

    private void installVerifiedBuild(MCEFInstallTransaction transaction, Path librariesDirectory,
                                      String expectedArchiveHash, String archiveUrl, int threads)
            throws IOException {
        String platformName = platform.getNormalizedName();
        Path archive = librariesDirectory.resolve("." + platformName + "-" + UUID.randomUUID() + ".tar.gz");
        try {
            MCEFDownloadListener.INSTANCE.setTask("Downloading Chromium Embedded Framework");
            String actualArchiveHash = MCEFHttpFetcher.retryTransient(() -> threads > 1
                    ? MCEFHttpRangeDownload.downloadFileMulti(archiveUrl, archive,
                            downloadLimits.maxArchiveBytes(), threads)
                    : MCEFHttpFetcher.downloadFile(archiveUrl, archive, downloadLimits.maxArchiveBytes()));
            if (!expectedArchiveHash.equalsIgnoreCase(actualArchiveHash)) {
                throw new IOException("Downloaded java-cef archive SHA-256 mismatch: expected "
                        + expectedArchiveHash + ", got " + actualArchiveHash);
            }
            installFromArchive(transaction, librariesDirectory, archive, expectedArchiveHash, true);
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    private void installFromArchive(MCEFInstallTransaction transaction, Path librariesDirectory, Path archive,
                                    String expectedArchiveHash, boolean deleteAfter) throws IOException {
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
            transaction.publish(stagedPlatformDirectory, expectedArchiveHash, extractedFiles);
            MCEFDownloadListener.INSTANCE.setProgress(1.0f);
        } catch (IOException exception) {
            failure = exception;
            throw exception;
        } finally {
            try {
                if (deleteAfter) {
                    Files.deleteIfExists(archive);
                }
                transaction.deleteStagingDirectory(stagingDirectory);
            } catch (IOException cleanupException) {
                if (failure != null) {
                    failure.addSuppressed(cleanupException);
                } else {
                    throw cleanupException;
                }
            }
        }
    }
}
