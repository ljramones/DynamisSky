package org.dynamisengine.sky.vulkan.lut;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import org.dynamisengine.gpu.api.compute.*;
import org.dynamisengine.sky.api.gpu.GpuImage2D;
import org.dynamisengine.sky.api.gpu.GpuImage3D;

/** Sky descriptors borrow Vulkan image views. DynamisGPU retains the owning image and memory. */
public class DynamisGpuMemoryOps implements GpuMemoryOps {
    private final GpuDevice device;
    private final Map<Long, GpuImage> images = new HashMap<>();

    public DynamisGpuMemoryOps(GpuDevice device) {
        if (device.interop().nativeDevice().backend() != Backend.VULKAN)
            throw new IllegalArgumentException("Sky's Vulkan renderer requires a Vulkan device");
        this.device = device;
    }

    private long allocate(ImageDescriptor.Shape shape, int width, int height, int depth, int format) {
        if (format != SkyLutResources.VK_FORMAT_R16G16B16A16_SFLOAT)
            throw new IllegalArgumentException("Unsupported sky LUT format: " + format);
        var descriptor = new ImageDescriptor(shape, width, height, depth, ImageDescriptor.Format.RGBA16_FLOAT,
                EnumSet.allOf(ImageDescriptor.Usage.class));
        if (!device.supportsSampling(descriptor, SamplerDescriptor.linearClamp()))
            throw new ComputeException(ComputeException.Code.UNSUPPORTED, "Sky requires linearly filtered RGBA16F LUTs");
        GpuImage owner = device.createImage(descriptor);
        try {
            long view = device.interop().nativeImage(owner).view();
            images.put(view, owner);
            return view;
        } catch (RuntimeException | Error failure) { owner.close(); throw failure; }
    }
    @Override public GpuImage2DAlloc createImage2D(int width, int height, int format) {
        long view = allocate(ImageDescriptor.Shape.D2, width, height, 1, format);
        return new GpuImage2DAlloc(new GpuImage2D(view, width, height), 0, format);
    }
    @Override public GpuImage3DAlloc createImage3D(int width, int height, int depth, int format) {
        long view = allocate(ImageDescriptor.Shape.D3, width, height, depth, format);
        return new GpuImage3DAlloc(new GpuImage3D(view, width, height, depth), 0, format);
    }
    /** Owned reference, also usable for diagnostics or recording a LUT update. */
    public GpuImage retainImage(long view) {
        GpuImage image = images.get(view);
        if (image == null) throw new IllegalArgumentException("Unknown sky LUT view");
        return image.retain();
    }
    @Override public void destroyImage(long view, long memoryHandle) {
        GpuImage owner = images.remove(view);
        if (owner != null) owner.close();
    }
    @Override public GpuResourceLease retainForDraw() {
        var lease = new GpuResourceLease();
        try { images.values().forEach(lease::retain); return lease; }
        catch (RuntimeException | Error failure) { lease.close(); throw failure; }
    }
}
