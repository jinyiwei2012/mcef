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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/** Resolves the java-cef revision embedded in this build or its development checkout. */
public final class JcefCommitResolver {
    private static final Pattern COMMIT = Pattern.compile("[0-9a-fA-F]{40}");
    private static final int MAX_SCAN_DEPTH = 3;
    private static volatile String cachedCommit;

    private JcefCommitResolver() {
    }

    public static String resolve() throws IOException {
        // Return cached result if available
        if (cachedCommit != null) {
            return cachedCommit;
        }

        synchronized (JcefCommitResolver.class) {
            // Double-check after acquiring lock
            if (cachedCommit != null) {
                return cachedCommit;
            }

            String embedded = resolveFromOwnJar();
            if (embedded != null) {
                cachedCommit = embedded;
                return embedded;
            }
            Path checkout = findCheckout();
            if (checkout == null) {
                throw new IOException("java-cef commit is not embedded and no development checkout was found");
            }
            Process process = new ProcessBuilder("git", "-C", checkout.toString(), "rev-parse", "HEAD")
                    .redirectErrorStream(true).start();
            try {
                if (!process.waitFor(3, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    throw new IOException("Timed out resolving java-cef git commit");
                }
                String value;
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    value = reader.readLine();
                }
                if (process.exitValue() != 0 || !isValid(value)) {
                    throw new IOException("Unable to resolve a valid java-cef git commit");
                }
                String result = value.toLowerCase(Locale.ROOT);
                cachedCommit = result;
                return result;
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted resolving java-cef git commit", error);
            }
        }
    }

    /** Clears the cached commit value, useful for testing. */
    static void clearCache() {
        synchronized (JcefCommitResolver.class) {
            cachedCommit = null;
        }
    }

    private static String resolveFromOwnJar() throws IOException {
        CodeSource source = JcefCommitResolver.class.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) {
            return null;
        }
        Path codeSource;
        try {
            // getLocation().getPath() yields "/C:/..." on Windows, which Path.of rejects.
            codeSource = Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException | FileSystemNotFoundException error) {
            throw new IOException("Unable to locate the MCEF jar to read java-cef-commit", error);
        }
        if (!Files.isRegularFile(codeSource) || !codeSource.toString().endsWith(".jar")) {
            return null;
        }
        try (JarFile jar = new JarFile(codeSource.toFile())) {
            if (jar.getManifest() == null) {
                return null;
            }
            String value = jar.getManifest().getMainAttributes().getValue("java-cef-commit");
            return isValid(value) ? value.toLowerCase(Locale.ROOT) : null;
        }
    }

    private static Path findCheckout() {
        Path start = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        int depth = 0;
        for (Path current = start; current != null && depth < MAX_SCAN_DEPTH; current = current.getParent(), depth++) {
            Path checkout = current.resolve("common").resolve("java-cef");
            if (Files.isDirectory(checkout.resolve(".git")) || Files.isRegularFile(checkout.resolve(".git"))) {
                return checkout;
            }
        }
        return null;
    }

    static boolean isValid(String value) {
        return value != null && COMMIT.matcher(value.trim()).matches();
    }
}
