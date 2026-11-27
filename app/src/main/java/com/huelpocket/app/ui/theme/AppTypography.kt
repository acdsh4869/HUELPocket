package com.huelpocket.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.huelpocket.app.R
import com.huelpocket.glassui.GlassTypography

/**
 * HarmonyOS Sans 三档字重。
 *
 * Medium 同时挂在 Medium(500) 与 SemiBold(600) 上：全项目有 15 处 `fontWeight = SemiBold`，
 * 若不给 600 一个真实字重，Compose 会就近取 Bold(700)，标题会明显偏粗、与用户要求的
 * "Medium（中黑）"不符。用同一份 Medium 字形兜住 600，视觉稳定。
 */
val HarmonySans: FontFamily = FontFamily(
    Font(R.font.harmonyos_sans_regular, FontWeight.Normal),
    Font(R.font.harmonyos_sans_medium, FontWeight.Medium),
    Font(R.font.harmonyos_sans_medium, FontWeight.SemiBold),
    Font(R.font.harmonyos_sans_bold, FontWeight.Bold),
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
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 28.sp,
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
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 24.sp,
        lineHeight = 32.sp, letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 17.sp,
        lineHeight = 23.sp, letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 15.sp,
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
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 15.sp,
        lineHeight = 20.sp, letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 13.sp,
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
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 24.sp,
        lineHeight = 32.sp, letterSpacing = (-0.2).sp,
    ),
    title = TextStyle(
        fontFamily = HarmonySans, fontWeight = FontWeight.Medium, fontSize = 17.sp,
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
