package com.otrong.carcontrol.handheld;

import android.annotation.TargetApi;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Build;
import android.view.View;

@TargetApi(33)
public final class Api33LiquidGlassShaderBridge {
    public static final String LIQUID_GLASS_AGSL_SHADER =
            "uniform shader content;\n"
            + "uniform float2 uResolution;\n"
            + "uniform float2 uLensCenter;\n"
            + "uniform float2 uLensHalfSize;\n"
            + "uniform float uCornerRadius;\n"
            + "uniform float uLift;\n"
            + "uniform float uDayMode;\n"
            + "\n"
            + "float sdRoundRect(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - b + float2(r);\n"
            + "    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float r = min(uCornerRadius, min(uLensHalfSize.x, uLensHalfSize.y));\n"
            + "    float2 p = fragCoord - uLensCenter;\n"
            + "    float d = sdRoundRect(p, uLensHalfSize, r);\n"
            + "    float shadowSpan = max(2.0, r * 0.26) * uLift;\n"
            + "    if (d > shadowSpan + 2.0) {\n"
            + "        return half4(0.0);\n"
            + "    }\n"
            + "    float shadowA = 0.0;\n"
            + "    float3 shadowPremul = float3(0.0);\n"
            + "    if (uLift > 0.01) {\n"
            + "        float2 sp = fragCoord - float2(uLensCenter.x, uLensCenter.y + r * 0.09 * uLift);\n"
            + "        float sd = sdRoundRect(sp, uLensHalfSize, r);\n"
            + "        float sFalloff = 1.0 - smoothstep(0.0, max(1.0, shadowSpan), max(0.0, sd));\n"
            + "        shadowA = sFalloff * sFalloff * mix(0.32, 0.14, uDayMode) * uLift;\n"
            + "        float3 sColor = mix(float3(0.0, 0.02, 0.06), float3(0.06, 0.09, 0.16), uDayMode);\n"
            + "        shadowPremul = sColor * shadowA;\n"
            + "    }\n"
            + "    if (d >= 0.75) {\n"
            + "        return half4(half3(shadowPremul), half(shadowA));\n"
            + "    }\n"
            + "\n"
            + "    float edgeCoverage = 1.0 - smoothstep(-0.85, 0.75, d);\n"
            + "    float eps = 1.25;\n"
            + "    float dx = sdRoundRect(p + float2(eps, 0.0), uLensHalfSize, r)\n"
            + "             - sdRoundRect(p - float2(eps, 0.0), uLensHalfSize, r);\n"
            + "    float dy = sdRoundRect(p + float2(0.0, eps), uLensHalfSize, r)\n"
            + "             - sdRoundRect(p - float2(0.0, eps), uLensHalfSize, r);\n"
            + "    float2 grad = float2(dx, dy);\n"
            + "    float gradLen = length(grad);\n"
            + "    float2 normal = (gradLen > 0.0001) ? (grad / gradLen) : float2(0.0, -1.0);\n"
            + "\n"
            + "    float bevelWidth = max(4.0, r * 0.60);\n"
            + "    float bevelT = clamp(1.0 + d / bevelWidth, 0.0, 1.0);\n"
            + "    float bevelCurve = bevelT * bevelT * sqrt(max(bevelT, 0.0));\n"
            + "    float maxShift = r * 0.48 * uLift;\n"
            + "    float2 domeOffset = p * (0.042 * uLift);\n"
            + "    float2 refractVec = domeOffset + normal * (bevelCurve * maxShift);\n"
            + "\n"
            + "    float2 minBound = float2(1.0, 1.0);\n"
            + "    float2 maxBound = max(minBound, uResolution - float2(1.0, 1.0));\n"
            + "    float disp = 0.16 * bevelCurve * uLift;\n"
            + "    float2 uvR = clamp(fragCoord - refractVec * (1.0 - disp), minBound, maxBound);\n"
            + "    float2 uvG = clamp(fragCoord - refractVec, minBound, maxBound);\n"
            + "    float2 uvB = clamp(fragCoord - refractVec * (1.0 + disp), minBound, maxBound);\n"
            + "\n"
            + "    half4 cR = content.eval(uvR);\n"
            + "    half4 cG = content.eval(uvG);\n"
            + "    half4 cB = content.eval(uvB);\n"
            + "    float baseA = max(0.0001, float(cG.a));\n"
            + "    float3 rgb = float3(\n"
            + "            float(cR.r) / max(0.0001, float(cR.a)),\n"
            + "            float(cG.g) / baseA,\n"
            + "            float(cB.b) / max(0.0001, float(cB.a)));\n"
            + "\n"
            + "    float fresnel = bevelCurve * bevelCurve * uLift;\n"
            + "    float dirTL = max(0.0, dot(normal, float2(-0.5547, -0.8320)));\n"
            + "    float dirBR = max(0.0, dot(normal, float2(0.6000, 0.8000)));\n"
            + "    float rimBand = smoothstep(-3.4, -0.9, d) * (1.0 - smoothstep(-0.7, 0.70, d));\n"
            + "    float spec = (fresnel * (0.13 + 0.24 * dirTL + 0.12 * dirBR)\n"
            + "               + rimBand * (0.20 + 0.44 * dirTL + 0.24 * dirBR)) * uLift;\n"
            + "    rgb = rgb + float3(spec * mix(0.68, 0.94, uDayMode));\n"
            + "\n"
            + "    float meniscusContour = rimBand * mix(0.26, 0.15, uDayMode) * uLift;\n"
            + "    float3 contourColor = mix(float3(0.76, 0.88, 1.0), float3(0.16, 0.42, 0.90), uDayMode);\n"
            + "    rgb = clamp(mix(rgb, contourColor, meniscusContour), float3(0.0), float3(1.0));\n"
            + "\n"
            + "    float3 outPremul = rgb * edgeCoverage + shadowPremul * (1.0 - edgeCoverage);\n"
            + "    float outA = edgeCoverage + shadowA * (1.0 - edgeCoverage);\n"
            + "    return half4(half3(outPremul), half(outA));\n"
            + "}\n";

    private final RuntimeShader shader;

    private Api33LiquidGlassShaderBridge(RuntimeShader shader) {
        this.shader = shader;
    }

    public static Api33LiquidGlassShaderBridge tryCreate() {
        if (Build.VERSION.SDK_INT < 33) return null;
        try {
            return new Api33LiquidGlassShaderBridge(new RuntimeShader(LIQUID_GLASS_AGSL_SHADER));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public boolean applyToView(
            View target,
            int width,
            int height,
            float cx,
            float cy,
            float hx,
            float hy,
            float cornerRadius,
            float lift,
            boolean dayMode) {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            shader.setFloatUniform("uResolution", (float) width, (float) height);
            shader.setFloatUniform("uLensCenter", cx, cy);
            shader.setFloatUniform("uLensHalfSize", hx, hy);
            shader.setFloatUniform("uCornerRadius", Math.max(1f, cornerRadius));
            shader.setFloatUniform("uLift", Math.max(0f, Math.min(1f, lift)));
            shader.setFloatUniform("uDayMode", dayMode ? 1f : 0f);
            target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void clearFromView(View target) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                target.setRenderEffect(null);
            } catch (Throwable ignored) {
                // Ignore stub/teardown failures
            }
        }
    }
}
