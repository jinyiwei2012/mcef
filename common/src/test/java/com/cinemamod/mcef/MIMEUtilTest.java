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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class MIMEUtilTest {
    @Test
    void resolvesCommonWebAssets() {
        assertEquals("text/html", MIMEUtil.mimeFromExtension("html"));
        assertEquals("text/css", MIMEUtil.mimeFromExtension("css"));
        assertEquals("text/javascript", MIMEUtil.mimeFromExtension("js"));
        assertEquals("text/javascript", MIMEUtil.mimeFromExtension("mjs"));
        assertEquals("application/json", MIMEUtil.mimeFromExtension("map"));
        assertEquals("application/wasm", MIMEUtil.mimeFromExtension("wasm"));
        assertEquals("application/manifest+json", MIMEUtil.mimeFromExtension("webmanifest"));
        assertEquals("font/woff2", MIMEUtil.mimeFromExtension("woff2"));
        assertEquals("image/avif", MIMEUtil.mimeFromExtension("avif"));
    }

    @Test
    void toleratesCaseWhitespaceAndLeadingDot() {
        assertEquals("image/png", MIMEUtil.mimeFromExtension("PNG"));
        assertEquals("image/png", MIMEUtil.mimeFromExtension(" .png "));
        assertEquals("image/jpeg", MIMEUtil.mimeFromExtension(".JpEg"));
    }

    @Test
    void rejectsUnknownAndEmptyExtensions() {
        assertNull(MIMEUtil.mimeFromExtension("not-a-real-extension"));
        assertNull(MIMEUtil.mimeFromExtension(""));
        assertNull(MIMEUtil.mimeFromExtension("."));
        assertNull(MIMEUtil.mimeFromExtension(null));
    }
}
