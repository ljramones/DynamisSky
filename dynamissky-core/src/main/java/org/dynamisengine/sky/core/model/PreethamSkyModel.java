package org.dynamisengine.sky.core.model;

import org.dynamisengine.vectrix.core.Vector3f;

import static org.dynamisengine.vectrix.core.Math.clamp;

/**
 * Lightweight Preetham-style approximation with xyY output.
 */
public final class PreethamSkyModel implements AnalyticalSkyModel {
    private final float turbidity;

    public PreethamSkyModel(float turbidity) {
        if (!Float.isFinite(turbidity) || turbidity < 1f) {
            throw new IllegalArgumentException("turbidity must be finite and >= 1");
        }
        this.turbidity = turbidity;
    }

    @Override
    public Vector3f evaluate(Vector3f viewDir, Vector3f sunDir) {
        Vector3f v = new Vector3f(viewDir).normalize();
        Vector3f s = new Vector3f(sunDir).normalize();

        float cosTheta = java.lang.Math.max(0f, v.y);
        float cosGamma = clamp(-1f, 1f, v.dot(s));
        float gamma = (float) java.lang.Math.acos(cosGamma);

        float x = clamp(0.2f, 0.4f, 0.26f + 0.03f * (1f - cosTheta) + 0.008f * turbidity);
        float y = clamp(0.2f, 0.45f, 0.28f + 0.03f * cosTheta + 0.004f * turbidity);
        float Y = java.lang.Math.max(0.01f, (1.0f + cosTheta) * 0.5f * (1.2f - 0.25f * gamma));

        return new Vector3f(x, y, Y);
    }
}
