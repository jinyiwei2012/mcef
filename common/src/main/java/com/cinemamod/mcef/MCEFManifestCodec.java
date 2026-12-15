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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Reads, writes and validates the java-cef installation integrity manifest. */
final class MCEFManifestCodec {
    static final String MANIFEST_VERSION = "1";
    static final int MAX_MANIFEST_FILES = 100_000;
    static final int MAX_MANIFEST_PATH_LENGTH = 4096;
    private static final Pattern MANIFEST_FILE_KEY_PATTERN = Pattern.compile("file\\.(\\d+)\\.(path|length|sha256)");

    private MCEFManifestCodec() {
    }

    static Properties load(Path path) throws IOException {
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            properties.load(input);
        }
        return properties;
    }

    /** Shared manifest header check for both full and fast validation paths. */
    static boolean hasValidHeader(Properties manifest, MCEFPlatform platform, String javaCefCommitHash,
                                  String expectedArchiveHash) {
        if (!MANIFEST_VERSION.equals(manifest.getProperty("manifest.version"))
                || !platform.getNormalizedName().equals(manifest.getProperty("platform"))
                || !javaCefCommitHash.equals(manifest.getProperty("java-cef.commit"))) {
            return false;
        }
        String archiveHash = manifest.getProperty("archive.sha256");
        return MCEFSha256.isSha256(archiveHash)
                && (expectedArchiveHash == null || expectedArchiveHash.equals(archiveHash));
    }

    static int parseFileCount(Properties manifest) {
        try {
            return Integer.parseInt(manifest.getProperty("file.count", "-1"));
        } catch (NumberFormatException exception) {
            return -1;
        }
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

    static void write(Path manifestPath, MCEFPlatform platform, String javaCefCommitHash,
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
        MCEFAtomicFiles.writeAtomically(manifestPath,
                output -> manifest.store(output, "MCEF java-cef integrity manifest"));
    }
}
