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
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses java-cef checksum files and computes SHA-256 digests. */
final class MCEFSha256 {
    private static final int BUFFER_SIZE = 8192;
    private static final String SHA_256_PATTERN_TEXT = "([0-9a-fA-F]{64})";
    private static final Pattern BARE_CHECKSUM_PATTERN = Pattern.compile(SHA_256_PATTERN_TEXT);
    private static final Pattern SHA_256_SUM_PATTERN =
            Pattern.compile(SHA_256_PATTERN_TEXT + "\\h+[ *]([^\\r\\n]+)");
    private static final Pattern POWERSHELL_HEADER_PATTERN =
            Pattern.compile("Algorithm\\h+Hash\\h+Path\\h*", Pattern.CASE_INSENSITIVE);
    private static final Pattern POWERSHELL_SEPARATOR_PATTERN = Pattern.compile("-+\\h+-+\\h+-+\\h*");
    private static final Pattern POWERSHELL_CHECKSUM_PATTERN =
            Pattern.compile("SHA256\\h+" + SHA_256_PATTERN_TEXT + "\\h+.+", Pattern.CASE_INSENSITIVE);

    private MCEFSha256() {
    }

    static String parseChecksum(String content) throws MalformedChecksumException {
        String[] lines = content.split("\\R", -1);
        int firstLine = 0;
        while (firstLine < lines.length && lines[firstLine].isBlank()) {
            firstLine++;
        }
        int lastLine = lines.length - 1;
        while (lastLine >= firstLine && lines[lastLine].isBlank()) {
            lastLine--;
        }

        String parsed = tryParseSingleLine(lines, firstLine, lastLine);
        if (parsed == null) {
            parsed = tryParsePowerShell(lines, firstLine, lastLine);
        }
        if (parsed == null) {
            throw new MalformedChecksumException("Checksum content has an unsupported format");
        }
        return parsed;
    }

    private static String tryParseSingleLine(String[] lines, int firstLine, int lastLine) {
        if (firstLine != lastLine || firstLine >= lines.length) {
            return null;
        }
        Matcher bareChecksum = BARE_CHECKSUM_PATTERN.matcher(lines[firstLine]);
        if (bareChecksum.matches()) {
            return bareChecksum.group(1).toUpperCase(Locale.ROOT);
        }
        Matcher sha256Sum = SHA_256_SUM_PATTERN.matcher(lines[firstLine]);
        return sha256Sum.matches() ? sha256Sum.group(1).toUpperCase(Locale.ROOT) : null;
    }

    private static String tryParsePowerShell(String[] lines, int firstLine, int lastLine) {
        if (lastLine - firstLine != 2
                || !POWERSHELL_HEADER_PATTERN.matcher(lines[firstLine]).matches()
                || !POWERSHELL_SEPARATOR_PATTERN.matcher(lines[firstLine + 1]).matches()) {
            return null;
        }
        Matcher checksum = POWERSHELL_CHECKSUM_PATTERN.matcher(lines[lastLine]);
        return checksum.matches() ? checksum.group(1).toUpperCase(Locale.ROOT) : null;
    }

    static String sha256(Path path) throws IOException {
        MessageDigest digest = newDigest();
        try (InputStream input = new DigestInputStream(Files.newInputStream(path), digest)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            while (input.read(buffer) != -1) {
                // DigestInputStream updates the digest
            }
        }
        return toHex(digest.digest());
    }

    static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    static String toHex(byte[] bytes) {
        return HexFormat.of().withUpperCase().formatHex(bytes);
    }

    static boolean isSha256(String value) {
        return value != null && BARE_CHECKSUM_PATTERN.matcher(value).matches();
    }

    static final class MalformedChecksumException extends IOException {
        private static final long serialVersionUID = 1L;

        MalformedChecksumException(String message) {
            super(message);
        }
    }
}
