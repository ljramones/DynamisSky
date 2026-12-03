package org.dynamisengine.sky.vulkan.integration;

import org.dynamisengine.light.impl.common.sky.SkyRenderBridge;
import org.dynamisengine.sky.api.state.SunState;
import org.dynamisengine.sky.vulkan.SkyConfig;
import org.dynamisengine.gpu.vulkan.compute.VulkanProvider;
import org.dynamisengine.vectrix.core.Matrix4f;

/**
 * {@link SkyRenderBridge} implementation that delegates to {@link VulkanSkyIntegration}.
 */
public final class SkyRenderBridgeProvider implements SkyRenderBridge {

    private VulkanSkyIntegration integration;
    private org.dynamisengine.gpu.api.compute.GpuDevice renderer;
    private boolean disabled;

    @Override
    public boolean initialize(InitContext context) {
        if (integration != null) shutdown();
        try {
            SkyConfig config = SkyConfig.builder().build();

            var device = VulkanProvider.rendererDevice(context.deviceHandle());
            if (device.interop().nativeDevice().physicalDevice() != context.physicalDeviceHandle()) return false;
            integration = VulkanSkyIntegration.create(device, context.renderPass(), context.descriptorPool(), config);
            renderer = device;
            disabled = false;
            return true;
        } catch (Throwable t) {
            integration = null;
            return false;
        }
    }

    @Override
    public void updateAndRecord(long commandBuffer, int frameIndex, float deltaTime,
                                float[] invViewProjMatrix, float[] viewProjMatrix) {
        if (integration == null || disabled) return;

        try {
            integration.updateDefaultCamera(commandBuffer, deltaTime, frameIndex);
            integration.recordBackground(commandBuffer, arrayToMatrix(invViewProjMatrix), frameIndex);
            integration.recordCelestial(commandBuffer, arrayToMatrix(viewProjMatrix), frameIndex);
        } catch (Throwable t) {
            // Keep the allocation owners until shutdown can retire the last submitted frame.
            disabled = true;
        }
    }

    @Override
    public float[] sunDirection() {
        if (integration == null) return null;
        SunState sun = integration.getSunState();
        if (sun == null) return null;
        return new float[]{sun.direction().x(), sun.direction().y(), sun.direction().z()};
    }

    @Override
    public float[] sunColor() {
        if (integration == null) return null;
        SunState sun = integration.getSunState();
        if (sun == null) return null;
        return new float[]{sun.color().r(), sun.color().g(), sun.color().b()};
    }

    @Override
    public float sunIntensity() {
        if (integration == null) return 1.0f;
        SunState sun = integration.getSunState();
        if (sun == null) return 1.0f;
        return sun.intensity();
    }

    @Override
    public void shutdown() {
        if (integration != null) {
            // This raw-handle SPI has no frame-fence callback. The host has submitted its final draw
            // on the shared queue before shutdown. A fence on a trailing submit covers that draw.
            try (var encoder = renderer.encoder(); var tail = renderer.queue().submit(encoder)) {
                if (!tail.await(java.time.Duration.ofSeconds(30))) throw new IllegalStateException("Sky renderer shutdown timed out");
            }
            integration.destroy();
            renderer = null;
            integration = null;
        }
    }

    private static Matrix4f arrayToMatrix(float[] a) {
        if (a == null || a.length < 16) {
            return new Matrix4f();
        }
        return new Matrix4f(
            a[0],  a[1],  a[2],  a[3],
            a[4],  a[5],  a[6],  a[7],
            a[8],  a[9],  a[10], a[11],
            a[12], a[13], a[14], a[15]
        );
    }

}
