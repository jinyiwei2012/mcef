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
import java.util.Map;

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
    private static final Map<String, String> MIME_TYPES = Map.ofEntries(
            // Documents and data
            Map.entry("htm", "text/html"),
            Map.entry("html", "text/html"),
            Map.entry("css", "text/css"),
            Map.entry("js", "text/javascript"),
            Map.entry("mjs", "text/javascript"),
            Map.entry("json", "application/json"),
            Map.entry("map", "application/json"),
            Map.entry("jsonml", "application/jsonml+json"),
            Map.entry("xml", "text/xml"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("tsv", "text/tab-separated-values"),
            Map.entry("md", "text/markdown"),
            Map.entry("yaml", "text/yaml"),
            Map.entry("yml", "text/yaml"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("webmanifest", "application/manifest+json"),
            Map.entry("wasm", "application/wasm"),
            Map.entry("jar", "application/java-archive"),
            Map.entry("ser", "application/java-serialized-object"),
            Map.entry("class", "application/java-vm"),
            Map.entry("wad", "application/x-doom"),
            // Archives
            Map.entry("xz", "application/x-xz"),
            Map.entry("tar", "application/x-tar"),
            Map.entry("cpio", "application/x-cpio"),
            Map.entry("7z", "application/x-7z-compressed"),
            Map.entry("zip", "application/zip"),
            // Images
            Map.entry("png", "image/png"),
            Map.entry("apng", "image/apng"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("bmp", "image/bmp"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("tif", "image/tiff"),
            Map.entry("tiff", "image/tiff"),
            Map.entry("svg", "image/svg+xml"),
            // Fonts
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("ttc", "font/collection"),
            Map.entry("eot", "application/vnd.ms-fontobject"),
            // Audio
            Map.entry("oga", "audio/ogg"),
            Map.entry("ogg", "audio/ogg"),
            Map.entry("spx", "audio/ogg"),
            Map.entry("opus", "audio/opus"),
            Map.entry("wav", "audio/wav"),
            Map.entry("flac", "audio/flac"),
            Map.entry("weba", "audio/webm"),
            Map.entry("m4a", "audio/mp4"),
            Map.entry("mp4a", "audio/mp4"),
            Map.entry("mid", "audio/midi"),
            Map.entry("midi", "audio/midi"),
            Map.entry("kar", "audio/midi"),
            Map.entry("rmi", "audio/midi"),
            Map.entry("mpga", "audio/mpeg"),
            Map.entry("mp2", "audio/mpeg"),
            Map.entry("mp2a", "audio/mpeg"),
            Map.entry("mp3", "audio/mpeg"),
            Map.entry("mp3a", "audio/mpeg"),
            Map.entry("m2a", "audio/mpeg"),
            // Video
            Map.entry("mp4", "video/mp4"),
            Map.entry("mp4v", "video/mp4"),
            Map.entry("mpg4", "video/mp4"),
            Map.entry("mpeg", "video/mpeg"),
            Map.entry("mpg", "video/mpeg"),
            Map.entry("mpe", "video/mpeg"),
            Map.entry("m1v", "video/mpeg"),
            Map.entry("m2v", "video/mpeg"),
            Map.entry("jpgv", "video/jpeg"),
            Map.entry("h264", "video/h264"),
            Map.entry("h261", "video/h261"),
            Map.entry("h263", "video/h263"),
            Map.entry("webm", "video/webm"),
            Map.entry("flv", "video/flv"),
            Map.entry("m4v", "video/m4v"),
            Map.entry("mkv", "video/x-matroska"),
            Map.entry("avi", "video/x-msvideo"),
            Map.entry("qt", "video/quicktime"),
            Map.entry("mov", "video/quicktime"),
            Map.entry("ogv", "video/ogg"),
            Map.entry("m3u8", "application/vnd.apple.mpegurl"));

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
        return MIME_TYPES.get(normalized.substring(start));
    }
}
