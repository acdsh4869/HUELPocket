package com.huelpocket.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.huelpocket.app.R
import com.huelpocket.glassui.GlassTypography

/**
 * HarmonyOS Sans：**只打包 Regular 一份字形**，并采用 [FontLoadingStrategy.Async] 异步加载。
 *
 * - 以前 Regular / Medium / Bold 三份 TTF 各约 8 MB，一共 24 MB 全进 APK；
 *   单 Regular 8.07 MB 若以默认 Blocking 方式加载会在首帧阻塞主线程解析整套字库，
 *   改为 [FontLoadingStrategy.Async] 后首帧先用系统字体立刻出图，字形解码完成后无感切换。
 * - Android 的合成粗体（`synthetic bold`）只在 `weight >= 600`（[FontWeight.SemiBold] 及以上）触发，
 *   `FontWeight.Medium (500)` 会塌缩回 `Normal (400)`；因此所有标题/标签槽位统一升档到
 *   [FontWeight.SemiBold]，确保标题与正文有真实字重层级。
 *
 * ⚠️ 千万不要把 Regular 再显式映射到 [FontWeight.Bold] 之类的高字重上：
 * 一旦某个字重有了"真实字形"，Compose 就不再为它做假粗体合成，
 * 标题会变成和正文一样粗细，层级直接塌掉。
 */
val HarmonySans: FontFamily = FontFamily(
    Font(
        resId = R.font.harmonyos_sans_regular,
        weight = FontWeight.Normal,
        loadingStrategy = FontLoadingStrategy.Async,
    ),
)

/** 等宽数字：倒计时跳秒时数字不会左右晃。 */
private const val TABULAR = "tnum"

/**
 * 全局排版。五级层级 + 行高 1.3–1.5×。
 *
 * 字号对照（用户需求 → 槽位）：
 *  - ① 页面大标题 24sp Medium      → titleLarge
 *  - ② 卡片标题 17sp / 次级标题 15sp Medium → titleMedium / titleSmall
 *  - ③ 正文 14sp Regular          → bodyMedium（主）/ bodyLarge 15sp（宽松）/ bodySmall 13sp
 *  - ④ 辅助说明 12–13sp Regular    → labelSmall 12sp / labelMedium 13sp / bodySmall 13sp
 *  - ⑤ 大数字 48–60sp Bold + tnum  → displayLarge/Medium/Small、headlineMedium/Small
 *
 * 行高比例均落在 1.19–1.5，其中大数字略紧（1.2 左右）属于排版惯例，不要强行拉到 1.3。
 */
val AppTypography: Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Bold, fontSize = 60.sp,
        lineHeight = 72.sp, letterSpacing = (-1.0).sp, fontFeatureSettings = TABULAR,
    ),
    displayMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Bold, fontSize = 56.sp,
        lineHeight = 68.sp, letterSpacing = (-0.8).sp, fontFeatureSettings = TABULAR,
    ),
    displaySmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Bold, fontSize = 52.sp,
        lineHeight = 62.sp, letterSpacing = (-0.6).sp, fontFeatureSettings = TABULAR,
    ),
    headlineLarge = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 28.sp,
        lineHeight = 38.sp, letterSpacing = (-0.3).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Bold, fontSize = 48.sp,
        lineHeight = 58.sp, letterSpacing = (-0.6).sp, fontFeatureSettings = TABULAR,
    ),
    headlineSmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Bold, fontSize = 30.sp,
        lineHeight = 38.sp, letterSpacing = (-0.4).sp, fontFeatureSettings = TABULAR,
    ),
    titleLarge = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 24.sp,
        lineHeight = 32.sp, letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
        lineHeight = 23.sp, letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 13.sp,
        lineHeight = 19.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
        lineHeight = 20.sp, letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        lineHeight = 18.sp, letterSpacing = 0.1.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 12.sp,
        lineHeight = 17.sp, letterSpacing = 0.1.sp,
    ),
)

/**
 * 同一套字体的 glass-ui 排版，供 GlassSurface / GlassButton / GlassControls 使用。
 * 数值与 AppTypography 对齐，别写另一套。
 */
val AppGlassTypography: GlassTypography = GlassTypography(
    largeTitle = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 24.sp,
        lineHeight = 32.sp, letterSpacing = (-0.2).sp,
    ),
    title = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
        lineHeight = 23.sp, letterSpacing = (-0.1).sp,
    ),
    body = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    caption = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Normal, fontSize = 13.sp,
        lineHeight = 18.sp, letterSpacing = 0.1.sp,
    ),
)

/**
 * 按需返回带衬线大标题或默认无衬线体排版：
 * 开启 [serifHeadlines] 时仅切换 `headlineLarge` / `titleLarge`，其余正文与等宽数字保持 [HarmonySans]。
 */
fun appTypography(serifHeadlines: Boolean): Typography = if (!serifHeadlines) {
    AppTypography
} else {
    AppTypography.copy(
        headlineLarge = AppTypography.headlineLarge.copy(fontFamily = FontFamily.Serif),
        titleLarge = AppTypography.titleLarge.copy(fontFamily = FontFamily.Serif),
    )
}

/** 同步 [AppGlassTypography] 大标题字体开关。 */
fun appGlassTypography(serifHeadlines: Boolean): GlassTypography = if (!serifHeadlines) {
    AppGlassTypography
} else {
    GlassTypography(
        largeTitle = AppGlassTypography.largeTitle.copy(fontFamily = FontFamily.Serif),
        title = AppGlassTypography.title,
        body = AppGlassTypography.body,
        caption = AppGlassTypography.caption,
    )
}
