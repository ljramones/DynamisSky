package org.dynamisengine.sky.vulkan.lut;

import org.dynamisengine.gpu.api.compute.GpuDevice;
import org.dynamisengine.gpu.vulkan.compute.VulkanProvider;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;

/** Compatibility constructor for hosts that already own the matching DynamisGPU device. */
@Deprecated
public final class LwjglGpuMemoryOps extends DynamisGpuMemoryOps {
    public LwjglGpuMemoryOps(VkDevice device, VkPhysicalDevice physicalDevice) {
        super(owner(device, physicalDevice));
    }

    private static GpuDevice owner(VkDevice logical, VkPhysicalDevice physical) {
        var owner = VulkanProvider.rendererDevice(logical.address());
        if (owner.interop().nativeDevice().physicalDevice() != physical.address())
            throw new IllegalArgumentException("Sky physical device differs from its renderer");
        return owner;
    }
}
