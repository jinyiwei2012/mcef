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

/** A java-cef download source. The path layout mirrors the upstream download host. */
record MCEFDownloadSource(String name, String host, boolean official) {
    String archiveUrl(String javaCefCommit, MCEFPlatform platform) {
        return baseUrl(javaCefCommit, platform) + ".tar.gz";
    }

    String checksumUrl(String javaCefCommit, MCEFPlatform platform) {
        return baseUrl(javaCefCommit, platform) + ".tar.gz.sha256";
    }

    private String baseUrl(String javaCefCommit, MCEFPlatform platform) {
        String normalizedHost = host;
        while (normalizedHost.endsWith("/")) {
            normalizedHost = normalizedHost.substring(0, normalizedHost.length() - 1);
        }
        return normalizedHost + "/java-cef-builds/" + javaCefCommit + "/" + platform.getNormalizedName();
    }
}
