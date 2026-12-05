package com.huelpocket.glassui.internal

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

/**
 * 液态玻璃折射与降级 RenderEffect 构建器。
 *
 * 参考 `Kyant0/AndroidLiquidGlass` 的光学模型：
 * - **API 33+**：先做可选柔焦模糊，再用 AGSL `RuntimeShader` 基于圆角矩形 SDF 法线计算圆弧透镜折射、
 *   边缘轻色散、饱和度增益、半透明底色、顶部柔光、方向性菲涅尔高光边框与背光内阴影。
 * - **API 32**：无 `RuntimeShader`，降级为 `RenderEffect` 模糊 + 饱和度增益（描边与内阴影由上层 Draw 补足）。
 * - **API 31 或静态模式**：不使用实时 `RenderEffect`，完全由纯半透明毛玻璃与渐变边框兜底，避免崩溃。
 *
 * 按 API 级别拆成独立 object，确保在 API 31/32 上类加载与 ART 校验绝不触碰 `RuntimeShader`。
 */
internal object LiquidGlassEffects {

    fun supportsRuntimeShader(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun supportsBlurRenderEffect(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2

    fun createShaderHandle(): Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LiquidGlassApi33.createShaderOrNull()
        } else {
            null
        }

    fun buildLiquidEffect(
        shaderHandle: Any?,
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        blurRadiusPx: Float,
        refractionHeightPx: Float,
        refractionAmountPx: Float,
        dispersion: Float,
        saturation: Float,
        tintColor: Color,
        rimLightColor: Color,
        rimShadowColor: Color,
        innerShadowAlpha: Float,
        isDark: Boolean,
    ): ComposeRenderEffect? {
        if (widthPx < 2f || heightPx < 2f) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shaderHandle != null) {
            return LiquidGlassApi33.build(
                shaderHandle = shaderHandle,
                widthPx = widthPx,
                heightPx = heightPx,
                cornerRadiusPx = cornerRadiusPx,
                blurRadiusPx = blurRadiusPx,
                refractionHeightPx = refractionHeightPx,
                refractionAmountPx = refractionAmountPx,
                dispersion = dispersion,
                saturation = saturation,
                tintColor = tintColor,
                rimLightColor = rimLightColor,
                rimShadowColor = rimShadowColor,
                innerShadowAlpha = innerShadowAlpha,
                isDark = isDark,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            return LiquidGlassApi31.buildBlur(blurRadiusPx, saturation)
        }
        return null
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private object LiquidGlassApi31 {
    fun buildBlur(blurRadiusPx: Float, saturation: Float): ComposeRenderEffect? {
        val blur = if (blurRadiusPx >= 0.5f) {
            RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
        } else {
            null
        }
        val colorFilter = if (kotlin.math.abs(saturation - 1f) > 0.01f) {
            RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) }),
            )
        } else {
            null
        }
        val combined = when {
            blur != null && colorFilter != null -> RenderEffect.createChainEffect(colorFilter, blur)
            blur != null -> blur
            colorFilter != null -> colorFilter
            else -> null
        }
        return combined?.asComposeRenderEffect()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object LiquidGlassApi33 {

    // 全部避免 pow(0, x)（部分 Adreno / Mali GPU 上会出 NaN），改用代数乘法与 sqrt 保持零黑点、零伪影。
    private const val AGSL_LIQUID_GLASS = """
        uniform shader content;
        uniform float2 size;
        uniform float cornerRadius;
        uniform float refractionHeight;
        uniform float refractionAmount;
        uniform float dispersion;
        uniform float saturation;
        uniform float4 tintColor;
        uniform float4 rimLightColor;
        uniform float4 rimShadowColor;
        uniform float innerShadowAlpha;
        uniform float isDark;

        float sdRoundedBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
        }

        half4 main(float2 coord) {
            float2 safeSize = max(size, float2(2.0));
            float2 halfSize = safeSize * 0.5;
            float r = clamp(cornerRadius, 1.0, min(halfSize.x, halfSize.y));
            float2 p = coord - halfSize;

            float d = sdRoundedBox(p, halfSize, r);
            float dist = max(-d, 0.0);

            // C1 连续圆角矩形 SDF 外法线（有限差分消除内折痕）
            float eps = 1.0;
            float gx = sdRoundedBox(p + float2(eps, 0.0), halfSize, r)
                     - sdRoundedBox(p - float2(eps, 0.0), halfSize, r);
            float gy = sdRoundedBox(p + float2(0.0, eps), halfSize, r)
                     - sdRoundedBox(p - float2(0.0, eps), halfSize, r);
            float2 grad = float2(gx, gy);
            float gradLen = length(grad);
            float2 normal = (gradLen > 1e-4) ? (grad / gradLen) : float2(0.0, -1.0);

            // 圆弧凸透镜折射曲线：越接近胶囊边缘曲率越陡，内部保持通透清晰
            float h = max(refractionHeight, 1.0);
            float t = clamp(1.0 - dist / h, 0.0, 1.0);
            float lens = 1.0 - sqrt(max(0.0, 1.0 - t * t));

            float2 baseOffset = -normal * (lens * refractionAmount);
            float2 lo = float2(0.5);
            float2 hi = safeSize - float2(0.5);

            float3 rgb;
            if (dispersion > 0.001 && lens > 0.001) {
                float2 cR = clamp(coord + baseOffset * (1.0 + dispersion), lo, hi);
                float2 cG = clamp(coord + baseOffset, lo, hi);
                float2 cB = clamp(coord + baseOffset * (1.0 - dispersion), lo, hi);
                rgb = float3(
                    content.eval(cR).r,
                    content.eval(cG).g,
                    content.eval(cB).b
                );
            } else {
                float2 c = clamp(coord + baseOffset, lo, hi);
                rgb = content.eval(c).rgb;
            }

            // 饱和度增益（通透液态质感）
            float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
            rgb = clamp(mix(float3(luma), rgb, saturation), 0.0, 1.0);

            // 半透明玻璃体着色
            rgb = mix(rgb, tintColor.rgb, clamp(tintColor.a, 0.0, 1.0));

            // 顶部柔光
            float yNorm = clamp(coord.y / safeSize.y, 0.0, 1.0);
            float topSheen = smoothstep(0.62, 0.0, yNorm);
            rgb += rimLightColor.rgb * (topSheen * (isDark > 0.5 ? 0.045 : 0.085));

            // 左上主光源方向（约 230°）
            float2 lightDir = float2(-0.6428, -0.7660);
            float align = dot(normal, lightDir);
            float lit = clamp(align, 0.0, 1.0);
            float shade = clamp(-align, 0.0, 1.0);
            float litMain = lit * sqrt(lit);
            float shadeMain = shade * sqrt(shade);
            float litBounce = shade * shade * 0.28;

            // 背光侧内阴影（增强玻璃厚度与凹陷立体感）
            float innerBevelBand = smoothstep(h * 0.65, 0.0, dist);
            float shadowMask = shade * innerBevelBand;
            rgb = mix(
                rgb,
                rimShadowColor.rgb,
                clamp(shadowMask * innerShadowAlpha * (isDark > 0.5 ? 1.35 : 0.85), 0.0, 0.45)
            );

            // 边缘焦散内高光
            float causticBand = smoothstep(h * 0.48, 0.0, dist);
            rgb += rimLightColor.rgb * (causticBand * (litMain * 0.14 + litBounce * 0.08) * rimLightColor.a);

            // 锐利菲涅尔高光边框（左上主高光 + 右下微弱反射光）
            float rimEdge = smoothstep(2.2, 0.0, dist);
            float rimSpec = rimEdge * (0.16 + litMain * 0.84 + litBounce);
            rgb = mix(
                rgb,
                rimLightColor.rgb,
                clamp(rimSpec * rimLightColor.a * (isDark > 0.5 ? 0.62 : 0.78), 0.0, 0.92)
            );

            // 浅色/深色右下细暗边，强化玻璃与白底的边界分离
            float darkEdge = smoothstep(1.8, 0.0, dist) * shadeMain;
            rgb = mix(
                rgb,
                rimShadowColor.rgb,
                clamp(darkEdge * rimShadowColor.a * (isDark > 0.5 ? 0.45 : 0.55), 0.0, 0.55)
            );

            return half4(clamp(rgb, 0.0, 1.0), 1.0);
        }
    """

    fun createShaderOrNull(): RuntimeShader? = runCatching { RuntimeShader(AGSL_LIQUID_GLASS) }.getOrNull()

    fun build(
        shaderHandle: Any,
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        blurRadiusPx: Float,
        refractionHeightPx: Float,
        refractionAmountPx: Float,
        dispersion: Float,
        saturation: Float,
        tintColor: Color,
        rimLightColor: Color,
        rimShadowColor: Color,
        innerShadowAlpha: Float,
        isDark: Boolean,
    ): ComposeRenderEffect? {
        val shader = shaderHandle as? RuntimeShader ?: return null
        return runCatching {
            shader.setFloatUniform("size", widthPx, heightPx)
            shader.setFloatUniform("cornerRadius", cornerRadiusPx)
            shader.setFloatUniform("refractionHeight", refractionHeightPx)
            shader.setFloatUniform("refractionAmount", refractionAmountPx)
            shader.setFloatUniform("dispersion", dispersion)
            shader.setFloatUniform("saturation", saturation)
            shader.setFloatUniform(
                "tintColor",
                tintColor.red,
                tintColor.green,
                tintColor.blue,
                tintColor.alpha,
            )
            shader.setFloatUniform(
                "rimLightColor",
                rimLightColor.red,
                rimLightColor.green,
                rimLightColor.blue,
                rimLightColor.alpha,
            )
            shader.setFloatUniform(
                "rimShadowColor",
                rimShadowColor.red,
                rimShadowColor.green,
                rimShadowColor.blue,
                rimShadowColor.alpha,
            )
            shader.setFloatUniform("innerShadowAlpha", innerShadowAlpha)
            shader.setFloatUniform("isDark", if (isDark) 1f else 0f)

            val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
            val combined = if (blurRadiusPx >= 0.5f) {
                val blur = RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
                // createChainEffect(outer, inner)：先应用 blur，再由 lens 对柔焦后的背景做折射并画锐利高光边框
                RenderEffect.createChainEffect(lens, blur)
            } else {
                lens
            }
            combined.asComposeRenderEffect()
        }.getOrNull()
    }
}
