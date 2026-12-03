package org.dynamisengine.sky.vulkan.integration;

import org.dynamisengine.sky.vulkan.SkyFrameContext;
import org.dynamisengine.sky.vulkan.lut.CameraState;

/**
 * Adapts renderer frame data to SkyFrameContext.
 */
public final class VulkanSkyFrameContextAdapter {
    private VulkanSkyFrameContextAdapter() {
    }

    public static SkyFrameContext adapt(long commandBuffer,
                                        VulkanCameraState cameraState,
                                        float deltaSeconds,
                                        int frameIndex) {
        CameraState camera = new CameraState(
                cameraState.position(),
                cameraState.nearPlane(),
                cameraState.farPlane(),
                cameraState.frustumTL(),
                cameraState.frustumTR(),
                cameraState.frustumBL());
        return SkyFrameContext.of(commandBuffer, camera, frameIndex, deltaSeconds);
    }
}
