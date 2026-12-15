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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Pure conversion of MCEF settings into CEF command-line switches and settings values. */
final class MCEFCefConfig {
    private MCEFCefConfig() {
    }

    static List<String> switches(boolean disableGpu) {
        List<String> switches = new ArrayList<>(List.of(
                "--autoplay-policy=no-user-gesture-required",
                "--disable-web-security",
                "--enable-widevine-cdm"
        ));
        if (disableGpu) {
            switches.add("--disable-gpu");
        }
        return List.copyOf(switches);
    }

    static String cachePath(boolean useCache, Path cacheDirectory) {
        return useCache ? cacheDirectory.toAbsolutePath().toString() : null;
    }

    record UserAgent(String value, String product) {
    }

    static UserAgent userAgent(String configuredUserAgent) {
        return configuredUserAgent != null
                ? new UserAgent(configuredUserAgent, null)
                : new UserAgent(null, "MCEF/2");
    }
}
