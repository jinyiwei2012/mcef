package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFRendererTest {
    @Test
    void delegatesTextureLifecycleAndUploadsToTextureOps() {
        FakeTextureOps ops = new FakeTextureOps();
        MCEFRenderer renderer = new MCEFRenderer(true, ops);

        renderer.initialize();
        assertEquals(7, renderer.getTextureID());
        assertTrue(renderer.isTransparent());
        assertEquals(1, ops.created);

        ByteBuffer pixels = ByteBuffer.allocateDirect(16);
        renderer.onPaint(pixels, 2, 2);
        assertEquals(1, ops.fullUploads);
        assertEquals(7, ops.lastFullTexture);
        assertEquals(true, ops.lastFullTransparent);
        assertEquals(2, ops.lastFullWidth);
        assertEquals(2, ops.lastFullHeight);

        renderer.onPaint(pixels, 1, 0, 1, 1);
        assertEquals(1, ops.regionUploads);
        assertEquals(1, ops.lastRegionX);
        assertEquals(0, ops.lastRegionY);
        assertEquals(1, ops.lastRegionWidth);
        assertEquals(1, ops.lastRegionHeight);

        renderer.cleanup();
        assertEquals(0, renderer.getTextureID());
        assertEquals(7, ops.deletedTexture);
        renderer.cleanup();
        assertEquals(7, ops.deletedTexture);
    }

    @Test
    void skipsUploadsBeforeInitializationAndAfterCleanup() {
        FakeTextureOps ops = new FakeTextureOps();
        MCEFRenderer renderer = new MCEFRenderer(false, ops);
        ByteBuffer pixels = ByteBuffer.allocateDirect(16);

        renderer.onPaint(pixels, 2, 2);
        renderer.onPaint(pixels, 0, 0, 1, 1);
        assertEquals(0, ops.fullUploads);
        assertEquals(0, ops.regionUploads);

        renderer.initialize();
        renderer.cleanup();
        renderer.onPaint(pixels, 2, 2);
        renderer.onPaint(pixels, 0, 0, 1, 1);
        assertEquals(0, ops.fullUploads);
        assertEquals(0, ops.regionUploads);
    }

    private static final class FakeTextureOps implements MCEFTextureOps {
        int created;
        int deletedTexture;
        int fullUploads;
        int regionUploads;
        int lastFullTexture;
        boolean lastFullTransparent;
        int lastFullWidth;
        int lastFullHeight;
        int lastRegionX;
        int lastRegionY;
        int lastRegionWidth;
        int lastRegionHeight;

        @Override
        public int createTexture() {
            created++;
            return 7;
        }

        @Override
        public void deleteTexture(int textureId) {
            deletedTexture = textureId;
        }

        @Override
        public void uploadFull(int textureId, boolean transparent, ByteBuffer buffer, int width, int height) {
            fullUploads++;
            lastFullTexture = textureId;
            lastFullTransparent = transparent;
            lastFullWidth = width;
            lastFullHeight = height;
        }

        @Override
        public void uploadRegion(ByteBuffer buffer, int x, int y, int width, int height) {
            regionUploads++;
            lastRegionX = x;
            lastRegionY = y;
            lastRegionWidth = width;
            lastRegionHeight = height;
        }
    }
}
