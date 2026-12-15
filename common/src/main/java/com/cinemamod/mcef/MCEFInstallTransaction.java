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
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Stages, publishes, rolls back and recovers one java-cef installation directory. */
final class MCEFInstallTransaction {
    interface FailureInjector {
        FailureInjector NONE = new FailureInjector() {
        };

        default void beforePlatformPublish() throws IOException {
        }

        default void beforeManifestCommit() throws IOException {
        }
    }

    private final Path librariesDirectory;
    private final MCEFPlatform platform;
    private final String javaCefCommitHash;
    private final FailureInjector failureInjector;

    MCEFInstallTransaction(Path librariesDirectory, MCEFPlatform platform, String javaCefCommitHash,
                           FailureInjector failureInjector) {
        this.librariesDirectory = librariesDirectory;
        this.platform = platform;
        this.javaCefCommitHash = javaCefCommitHash;
        this.failureInjector = failureInjector == null ? FailureInjector.NONE : failureInjector;
    }

    void publish(Path stagedPlatformDirectory, String archiveHash, List<MCEFInstalledFile> files)
            throws IOException {
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        Path backupDirectory = backupPath();
        Path manifest = MCEFInstallManifest.manifestPath(librariesDirectory, platform);
        Path manifestBackup = MCEFInstallManifest.manifestBackupPath(librariesDirectory, platform);
        boolean oldPlatformBackedUp = false;
        boolean oldManifestBackedUp = false;
        boolean newPlatformPublished = false;
        IOException failure = null;
        try {
            deleteOwnedTree(backupDirectory, backupDirectory.getFileName().toString());
            Files.deleteIfExists(manifestBackup);
            if (Files.exists(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
                MCEFInstallManifest.rejectSymlinkAncestors(librariesDirectory, platformDirectory);
                MCEFAtomicFiles.moveReplacing(platformDirectory, backupDirectory);
                oldPlatformBackedUp = true;
            }
            if (Files.exists(manifest, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Existing integrity manifest is not a regular file: " + manifest);
                }
                MCEFAtomicFiles.moveReplacing(manifest, manifestBackup);
                oldManifestBackedUp = true;
            }
            failureInjector.beforePlatformPublish();
            MCEFAtomicFiles.moveReplacing(stagedPlatformDirectory, platformDirectory);
            newPlatformPublished = true;
            failureInjector.beforeManifestCommit();
            MCEFInstallManifest.write(librariesDirectory, platform, javaCefCommitHash, archiveHash, files);
            MCEFInstallManifest.writeStamp(librariesDirectory, platform);
            Files.deleteIfExists(manifestBackup);
            deleteOwnedTree(backupDirectory, backupDirectory.getFileName().toString());
        } catch (IOException exception) {
            failure = exception;
            rollback(platformDirectory, backupDirectory, manifest, manifestBackup,
                    oldPlatformBackedUp, oldManifestBackedUp, newPlatformPublished, exception);
            throw exception;
        } finally {
            if (failure == null) {
                try {
                    Files.deleteIfExists(manifestBackup);
                } catch (IOException ignored) {
                    // Best-effort cleanup after a successful publish.
                }
            }
        }
    }

    private void rollback(Path platformDirectory, Path backupDirectory, Path manifest, Path manifestBackup,
                          boolean oldPlatformBackedUp, boolean oldManifestBackedUp, boolean newPlatformPublished,
                          IOException originalFailure) {
        try {
            if (newPlatformPublished) {
                deleteOwnedTree(platformDirectory, platformDirectory.getFileName().toString());
            }
            if (oldPlatformBackedUp && Files.exists(backupDirectory, LinkOption.NOFOLLOW_LINKS)) {
                MCEFAtomicFiles.moveReplacing(backupDirectory, platformDirectory);
            }
            if (oldManifestBackedUp && Files.exists(manifestBackup, LinkOption.NOFOLLOW_LINKS)) {
                Files.deleteIfExists(manifest);
                MCEFAtomicFiles.moveReplacing(manifestBackup, manifest);
            }
        } catch (IOException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }

    void recoverInterruptedInstall() throws IOException {
        Path platformDirectory = librariesDirectory.resolve(platform.getNormalizedName());
        Path backupDirectory = backupPath();
        Path manifest = MCEFInstallManifest.manifestPath(librariesDirectory, platform);
        Path manifestBackup = MCEFInstallManifest.manifestBackupPath(librariesDirectory, platform);
        if (MCEFInstallManifest.validate(librariesDirectory, null, platform, javaCefCommitHash)) {
            Files.deleteIfExists(manifestBackup);
            deleteOwnedTree(backupDirectory, backupDirectory.getFileName().toString());
            return;
        }
        if (Files.exists(backupDirectory, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.exists(platformDirectory, LinkOption.NOFOLLOW_LINKS)) {
                deleteOwnedTree(platformDirectory, platformDirectory.getFileName().toString());
            }
            MCEFAtomicFiles.moveReplacing(backupDirectory, platformDirectory);
        }
        if (Files.exists(manifestBackup, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(manifest);
            MCEFAtomicFiles.moveReplacing(manifestBackup, manifest);
        }
    }

    void deleteStagingDirectory(Path stagingDirectory) throws IOException {
        Path root = librariesDirectory.toAbsolutePath().normalize();
        Path staging = stagingDirectory.toAbsolutePath().normalize();
        if (!staging.startsWith(root) || staging.getParent() == null || !staging.getParent().equals(root)
                || !staging.getFileName().toString().contains("-staging-")) {
            throw new IOException("Refusing to delete unexpected staging directory: " + staging);
        }
        deleteTree(staging);
    }

    private Path backupPath() {
        return librariesDirectory.resolve("." + platform.getNormalizedName() + "-backup");
    }

    private void deleteOwnedTree(Path target, String expectedFileName) throws IOException {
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
}
