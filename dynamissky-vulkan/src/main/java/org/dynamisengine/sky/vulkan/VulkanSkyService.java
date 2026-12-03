package org.dynamisengine.sky.vulkan;

import org.dynamisengine.sky.api.ColorRgb;
import org.dynamisengine.sky.api.Vec3;
import org.dynamisengine.sky.api.config.AtmosphereConfig;
import org.dynamisengine.sky.api.descriptor.SkyDescriptor;
import org.dynamisengine.sky.api.descriptor.SkyModelType;
import org.dynamisengine.sky.api.gpu.SkyGpuResources;
import org.dynamisengine.sky.api.service.SkyService;
import org.dynamisengine.sky.api.state.MoonState;
import org.dynamisengine.sky.api.state.SunState;
import org.dynamisengine.sky.api.state.TimeOfDayState;
import org.dynamisengine.sky.api.state.WeatherState;
import org.dynamisengine.sky.core.SkyTypeAdapters;
import org.dynamisengine.vectrix.color.ColorSciencef;
import org.dynamisengine.sky.core.scheduler.TimeOfDayScheduler;
import org.dynamisengine.sky.core.stars.StarCatalog;
import org.dynamisengine.sky.core.solar.JulianDate;
import org.dynamisengine.sky.core.solar.LatLon;
import org.dynamisengine.sky.core.solar.SolarPosition;
import org.dynamisengine.sky.core.solar.SolarPositionCalculator;
import org.dynamisengine.sky.vulkan.internal.gpu.NoopSkyGpuBackendAdapter;
import org.dynamisengine.sky.vulkan.internal.gpu.SkyGpuBackendAdapter;
import org.dynamisengine.sky.vulkan.lut.AerialPerspectiveLutUpdater;
import org.dynamisengine.sky.vulkan.lut.CameraState;
import org.dynamisengine.sky.vulkan.lut.GpuMemoryOps;
import org.dynamisengine.sky.vulkan.lut.MultiScatteringLutBaker;
import org.dynamisengine.sky.vulkan.lut.SkyLutCache;
import org.dynamisengine.sky.vulkan.lut.SkyLutResources;
import org.dynamisengine.sky.vulkan.lut.SkyViewLutUpdater;
import org.dynamisengine.sky.vulkan.lut.TransmittanceLutBaker;
import org.dynamisengine.sky.vulkan.pass.HdriSkyPass;
import org.dynamisengine.sky.vulkan.pass.SkyBackgroundPass;
import org.dynamisengine.sky.vulkan.pass.SkyPassSelector;
import org.dynamisengine.sky.vulkan.pass.SkyPassUbo;
import org.dynamisengine.sky.vulkan.moon.MoonBillboardRenderer;
import org.dynamisengine.sky.vulkan.stars.StarFieldRenderer;
import org.dynamisengine.sky.vulkan.stars.StarPassUbo;
import org.dynamisengine.vectrix.core.Matrix4f;
import org.dynamisengine.vectrix.core.Vector3f;

/**
 * Top-level Vulkan-backed sky service coordinating LUT bake and per-frame updates.
 */
public final class VulkanSkyService implements SkyService {
    private final SkyLutResources lutResources;
    private final TransmittanceLutBaker transmittanceBaker;
    private final MultiScatteringLutBaker multiScatterBaker;
    private final SkyViewLutUpdater skyViewUpdater;
    private final AerialPerspectiveLutUpdater aerialUpdater;
    private final SkyLutCache lutCache;
    private final TimeOfDayScheduler scheduler;
    private final SkyBackgroundPass skyBackgroundPass;
    private final HdriSkyPass hdriSkyPass;
    private final SkyPassSelector skyPassSelector;
    private final StarFieldRenderer starFieldRenderer;
    private final MoonBillboardRenderer moonBillboardRenderer;
    private final SkyGpuBackendAdapter gpuBackendAdapter;

    private final LatLon latLon;

    private AtmosphereConfig atmosphereConfig;
    private WeatherState weatherState;
    private SkyDescriptor skyDescriptor;

    private SunState sunState;
    private MoonState moonState;
    private TimeOfDayState timeOfDayState;
    private int bakeDispatchCount;
    private String loadedHdriPath;

    private VulkanSkyService(
            SkyLutResources lutResources,
            TransmittanceLutBaker transmittanceBaker,
            MultiScatteringLutBaker multiScatterBaker,
            SkyViewLutUpdater skyViewUpdater,
            AerialPerspectiveLutUpdater aerialUpdater,
            SkyLutCache lutCache,
            TimeOfDayScheduler scheduler,
            SkyBackgroundPass skyBackgroundPass,
            HdriSkyPass hdriSkyPass,
            SkyPassSelector skyPassSelector,
            StarFieldRenderer starFieldRenderer,
            MoonBillboardRenderer moonBillboardRenderer,
            LatLon latLon,
            SkyConfig config,
            SkyGpuBackendAdapter gpuBackendAdapter) {
        this.lutResources = lutResources;
        this.transmittanceBaker = transmittanceBaker;
        this.multiScatterBaker = multiScatterBaker;
        this.skyViewUpdater = skyViewUpdater;
        this.aerialUpdater = aerialUpdater;
        this.lutCache = lutCache;
        this.scheduler = scheduler;
        this.skyBackgroundPass = skyBackgroundPass;
        this.hdriSkyPass = hdriSkyPass;
        this.skyPassSelector = skyPassSelector;
        this.starFieldRenderer = starFieldRenderer;
        this.moonBillboardRenderer = moonBillboardRenderer;
        this.latLon = latLon;
        this.gpuBackendAdapter = gpuBackendAdapter == null ? new NoopSkyGpuBackendAdapter() : gpuBackendAdapter;

        this.atmosphereConfig = config.atmosphere();
        this.weatherState = WeatherState.CLEAR;
        this.skyDescriptor = SkyDescriptor.builder()
                .model(config.model())
                .atmosphere(config.atmosphere())
                .weather(weatherState)
                .build();

        this.sunState = new SunState(new Vec3(0f, 1f, 0f), new ColorRgb(1f, 1f, 1f), 1f, 180d, 45d);
        this.moonState = new MoonState(new Vec3(0f, -1f, 0f), new ColorRgb(0.4f, 0.45f, 0.5f), 0.1f, 0.5f, 0.25f);
        this.timeOfDayState = new TimeOfDayState(config.startJulianDate(), 12d, config.timeMultiplier(), false, 1f, 5500);
    }

    public static VulkanSkyService create(long device, GpuMemoryOps memoryOps, SkyConfig config) {
        return create(device, memoryOps, config, new NoopSkyGpuBackendAdapter());
    }

    static VulkanSkyService create(long device, GpuMemoryOps memoryOps, SkyConfig config, SkyGpuBackendAdapter gpuBackendAdapter) {
        SkyLutResources luts = SkyLutResources.create(memoryOps);
        try {
            var descriptorSets = org.dynamisengine.sky.vulkan.descriptor.SkyDescriptorSets.create(luts);
            SkyBackgroundPass backgroundPass = SkyBackgroundPass.create(device, 0L, luts, descriptorSets);
            HdriSkyPass hdriPass = HdriSkyPass.create(device, 0L, memoryOps, descriptorSets);
            SkyPassSelector selector = new SkyPassSelector(backgroundPass, hdriPass);
            StarFieldRenderer starRenderer = StarFieldRenderer.create(device, 0L, memoryOps);
            MoonBillboardRenderer moonRenderer = MoonBillboardRenderer.create(device, 0L, memoryOps, 0L, 0L);
            starRenderer.uploadCatalog(new StarCatalog(9100), 0L);
            return new VulkanSkyService(
                    luts,
                    TransmittanceLutBaker.create(device, memoryOps, luts),
                    MultiScatteringLutBaker.create(device, memoryOps, luts),
                    SkyViewLutUpdater.create(device, memoryOps, luts),
                    AerialPerspectiveLutUpdater.create(device, memoryOps, luts),
                    new SkyLutCache(),
                    TimeOfDayScheduler.builder()
                            .startJulianDate(config.startJulianDate())
                            .timeZone(config.timeZoneHours())
                            .timeMultiplier(config.timeMultiplier())
                            .build(),
                    backgroundPass,
                    hdriPass,
                    selector,
                    starRenderer,
                    moonRenderer,
                    new LatLon(config.latitudeDegrees(), config.longitudeDegrees()),
                    config,
                    gpuBackendAdapter);
        } catch (RuntimeException | Error failure) {
            luts.destroy();
            throw failure;
        }
    }

    public void update(SkyFrameContext ctx) {
        gpuBackendAdapter.prepareFrame(ctx);
        SolarPosition solar = SolarPositionCalculator.compute(
                new JulianDate(timeOfDayState.julianDate()),
                latLon,
                new org.dynamisengine.sky.core.solar.TimeZoneOffset((float) 0));

        timeOfDayState = scheduler.advance(ctx.deltaSeconds(), solar.altitudeDegrees());
        solar = SolarPositionCalculator.compute(timeOfDayState.julianDate(), latLon);

        Vector3f sunDir = solar.toWorldDirection(new Vector3f(0f, 0f, -1f));
        Vector3f sunColorLinear = ColorSciencef.kelvinToLinearRgb(timeOfDayState.colorTemperatureKelvin(), new Vector3f());
        float sunIntensity = (float) java.lang.Math.max(0.05, java.lang.Math.sin(java.lang.Math.toRadians(solar.altitudeDegrees())) + 0.1);

        sunState = new SunState(
                SkyTypeAdapters.toApiVec3(sunDir),
                SkyTypeAdapters.toApiColor(sunColorLinear),
                sunIntensity,
                solar.azimuthDegrees(),
                solar.altitudeDegrees());

        Vector3f moonDir = new Vector3f(sunDir).negate().normalize();
        moonState = new MoonState(
                SkyTypeAdapters.toApiVec3(moonDir),
                new ColorRgb(0.4f, 0.44f, 0.5f),
                0.1f,
                0.5f,
                0.25f);

        if (lutCache.isDirty(atmosphereConfig)) {
            transmittanceBaker.bake(ctx.commandBuffer(), atmosphereConfig, ctx.frameIndex());
            multiScatterBaker.bake(ctx.commandBuffer(), atmosphereConfig, ctx.frameIndex());
            lutCache.markClean(atmosphereConfig);
            bakeDispatchCount++;
            transitionToShaderRead(lutResources.transmittanceLut().handle());
            transitionToShaderRead(lutResources.multiScatteringLut().handle());
        }

        skyViewUpdater.update(ctx.commandBuffer(), sunState, atmosphereConfig, ctx.frameIndex());
        transitionToShaderRead(lutResources.skyViewLut().handle());

        CameraState camera = ctx.camera() != null ? ctx.camera() : CameraState.defaultState();
        aerialUpdater.update(ctx.commandBuffer(), sunState, atmosphereConfig, camera, ctx.frameIndex());
        transitionToShaderRead(lutResources.aerialPerspectiveLut().handle());
    }

    private void transitionToShaderRead(long imageHandle) {
        gpuBackendAdapter.transitionToShaderRead(imageHandle);
    }

    public boolean isLutCacheDirty() {
        return lutCache.isDirty(atmosphereConfig);
    }

    public int bakeDispatchCount() {
        return bakeDispatchCount;
    }

    public void recordBackground(long commandBuffer, Matrix4f invViewProj, int frameIndex) {
        Vector3f sunDirection = new Vector3f(
                sunState.direction().x(),
                sunState.direction().y(),
                sunState.direction().z());
        SkyPassUbo ubo = SkyPassUbo.of(invViewProj, sunDirection);
        skyPassSelector.record(
                commandBuffer,
                ubo,
                skyDescriptor.model(),
                (float) java.lang.Math.toRadians(skyDescriptor.hdriRotationDegrees()),
                configHdriIntensity(),
                frameIndex);
    }

    private float configHdriIntensity() {
        return 1.0f;
    }

    public void recordCelestial(long commandBuffer, Matrix4f viewProj, int frameIndex) {
        float starVisibility = TimeOfDayScheduler.starVisibilityForSunAltitude(sunState.altitudeDegrees());
        StarPassUbo starUbo = StarPassUbo.of(viewProj, starVisibility, (float) timeOfDayState.localTimeHours(), 0.05f);
        starFieldRenderer.record(commandBuffer, starUbo, starVisibility, frameIndex);
        moonBillboardRenderer.record(commandBuffer, moonState, sunState, viewProj, frameIndex);
    }

    public org.dynamisengine.gpu.api.compute.GpuResourceLease retainForDraw() { return lutResources.retainForDraw(); }

    public void destroy() {
        starFieldRenderer.destroy();
        moonBillboardRenderer.destroy();
        skyBackgroundPass.destroy();
        hdriSkyPass.destroy();
        skyViewUpdater.destroy();
        aerialUpdater.destroy();
        transmittanceBaker.destroy();
        multiScatterBaker.destroy();
        lutResources.destroy();
    }

    @Override
    public SunState sunState() {
        return sunState;
    }

    @Override
    public MoonState moonState() {
        return moonState;
    }

    @Override
    public TimeOfDayState timeOfDayState() {
        return timeOfDayState;
    }

    @Override
    public WeatherState weatherState() {
        return weatherState;
    }

    @Override
    public AtmosphereConfig atmosphereConfig() {
        return atmosphereConfig;
    }

    @Override
    public SkyDescriptor skyDescriptor() {
        return skyDescriptor;
    }

    @Override
    public SkyGpuResources gpuResources() {
        return new SkyGpuResources(
                lutResources.transmittanceLut(),
                lutResources.multiScatteringLut(),
                lutResources.skyViewLut(),
                lutResources.aerialPerspectiveLut(),
                0L);
    }

    @Override
    public void applySkyDescriptor(SkyDescriptor descriptor) {
        setSkyDescriptor(descriptor);
    }

    public void setSkyDescriptor(SkyDescriptor descriptor) {
        this.skyDescriptor = descriptor;
        this.atmosphereConfig = descriptor.atmosphere();
        this.weatherState = descriptor.weather();

        if (descriptor.model() == SkyModelType.HDRI && descriptor.hdriPath() != null) {
            if (!descriptor.hdriPath().equals(loadedHdriPath)) {
                hdriSkyPass.loadHdri(descriptor.hdriPath(), 0L);
                loadedHdriPath = descriptor.hdriPath();
            }
        }
    }

    @Override
    public void setWeatherState(WeatherState weatherState) {
        this.weatherState = weatherState;
    }

    @Override
    public void setTimeMultiplier(double timeMultiplier) {
        scheduler.setTimeMultiplier(timeMultiplier);
    }

    @Override
    public void setTimeOfDayHours(double localTimeHours) {
        scheduler.setTimeOfDay(localTimeHours);
    }

    @Override
    public void lockTimeOfDay() {
        scheduler.lock();
    }

    @Override
    public void unlockTimeOfDay() {
        scheduler.unlock();
    }
}
