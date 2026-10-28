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

import java.util.Locale;

/**
 * Maps file extensions to media types.
 *
 * <p>This used to be a port of the {@code mime.types} table the 1.19.2 branch shipped. That table is
 * a public-domain copy of an /etc/mime.types snapshot and is missing most of the media types a
 * modern web page needs ({@code woff2}, {@code wasm}, {@code webmanifest}, {@code avif}, source
 * maps, ...), so the explicit table below is the single source of truth instead. Extend it when a
 * mod ships assets that are not covered yet.
 */
public final class MIMEUtil {
    private MIMEUtil() {
    }

    /**
     * Resolves the media type of a file extension.
     *
     * @param ext a bare extension such as {@code png}; surrounding whitespace, a leading dot and
     *            letter case are all tolerated
     * @return the media type, or {@code null} when the extension is unknown
     */
    public static String mimeFromExtension(String ext) {
        if (ext == null) return null;

        String normalized = ext.trim().toLowerCase(Locale.US);
        int start = 0;
        while (start < normalized.length() && normalized.charAt(start) == '.') {
            start++;
        }
        if (start == normalized.length()) return null;

        return switch (normalized.substring(start)) {
            // Documents and data
            case "htm", "html" -> "text/html";
            case "css" -> "text/css";
            case "js", "mjs" -> "text/javascript";
            case "json", "map" -> "application/json";
            case "jsonml" -> "application/jsonml+json";
            case "xml" -> "text/xml";
            case "txt" -> "text/plain";
            case "csv" -> "text/csv";
            case "tsv" -> "text/tab-separated-values";
            case "md" -> "text/markdown";
            case "yaml", "yml" -> "text/yaml";
            case "pdf" -> "application/pdf";
            case "webmanifest" -> "application/manifest+json";
            case "wasm" -> "application/wasm";
            case "jar" -> "application/java-archive";
            case "ser" -> "application/java-serialized-object";
            case "class" -> "application/java-vm";
            case "wad" -> "application/x-doom";
            // Archives
            case "xz" -> "application/x-xz";
            case "tar" -> "application/x-tar";
            case "cpio" -> "application/x-cpio";
            case "7z" -> "application/x-7z-compressed";
            case "zip" -> "application/zip";
            // Images
            case "png" -> "image/png";
            case "apng" -> "image/apng";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "bmp" -> "image/bmp";
            case "ico" -> "image/x-icon";
            case "webp" -> "image/webp";
            case "avif" -> "image/avif";
            case "tif", "tiff" -> "image/tiff";
            case "svg" -> "image/svg+xml";
            // Fonts
            case "woff" -> "font/woff";
            case "woff2" -> "font/woff2";
            case "ttf" -> "font/ttf";
            case "otf" -> "font/otf";
            case "ttc" -> "font/collection";
            case "eot" -> "application/vnd.ms-fontobject";
            // Audio
            case "oga", "ogg", "spx" -> "audio/ogg";
            case "opus" -> "audio/opus";
            case "wav" -> "audio/wav";
            case "flac" -> "audio/flac";
            case "weba" -> "audio/webm";
            case "m4a", "mp4a" -> "audio/mp4";
            case "mid", "midi", "kar", "rmi" -> "audio/midi";
            case "mpga", "mp2", "mp2a", "mp3", "mp3a", "m2a" -> "audio/mpeg";
            // Video
            case "mp4", "mp4v", "mpg4" -> "video/mp4";
            case "mpeg", "mpg", "mpe", "m1v", "m2v" -> "video/mpeg";
            case "jpgv" -> "video/jpeg";
            case "h264" -> "video/h264";
            case "h261" -> "video/h261";
            case "h263" -> "video/h263";
            case "webm" -> "video/webm";
            case "flv" -> "video/flv";
            case "m4v" -> "video/m4v";
            case "mkv" -> "video/x-matroska";
            case "avi" -> "video/x-msvideo";
            case "qt", "mov" -> "video/quicktime";
            case "ogv" -> "video/ogg";
            case "m3u8" -> "application/vnd.apple.mpegurl";
            default -> null;
        };
    }
}
