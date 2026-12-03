package org.dynamisengine.sky.vulkan.lut;

import org.dynamisengine.gpu.api.compute.*;
import org.dynamisengine.gpu.vulkan.compute.VulkanProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.time.Duration;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class SkyGpuImageTest {
    @Test @EnabledIfSystemProperty(named = "compute.vulkan.required", matches = "true")
    void aerialLutOwnsAll32SlicesOnTheRendererDevice() {
        try (var device = new VulkanProvider().adapters().getFirst().open()) {
            var ops = new DynamisGpuMemoryOps(device);
            var luts = SkyLutResources.create(ops);
            long view = luts.aerialPerspectiveLut().handle();
            try (var draw = luts.retainForDraw(); var image = ops.retainImage(view); var encoder = device.encoder()) {
                assertEquals(view, device.interop().nativeImage(image).view());
                int slice = 32 * 32 * 8;
                byte[] data = new byte[32 * slice];
                Arrays.fill(data, 0, slice, (byte)0x23);
                Arrays.fill(data, 31 * slice, 32 * slice, (byte)0x79);
                GpuImages.upload(encoder, image, data);
                try (var upload = device.queue().submit(encoder)) {
                    luts.destroy();
                    luts.destroy();
                    assertTrue(upload.await(Duration.ofSeconds(20)));
                    assertArrayEquals(data, GpuImages.readback(image, Duration.ofSeconds(20)));
                }
                assertThrows(IllegalArgumentException.class, () -> ops.retainImage(view));
            }
        }
    }

    @Test void partialLutConstructionReleasesEarlierImages() {
        var destroyed = new java.util.ArrayList<Long>();
        var failing = new GpuMemoryOps() {
            long next;
            public GpuImage2DAlloc createImage2D(int w, int h, int format) {
                return new GpuImage2DAlloc(new org.dynamisengine.sky.api.gpu.GpuImage2D(++next, w, h), 0, format);
            }
            public GpuImage3DAlloc createImage3D(int w, int h, int d, int format) {
                throw new IllegalStateException("allocation failure");
            }
            public void destroyImage(long handle, long memory) { destroyed.add(handle); }
        };
        assertThrows(IllegalStateException.class, () -> SkyLutResources.create(failing));
        assertEquals(java.util.List.of(3L, 2L, 1L), destroyed);
    }
}
