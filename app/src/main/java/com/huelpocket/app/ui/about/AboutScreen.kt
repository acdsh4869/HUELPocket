package com.huelpocket.app.ui.about

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.BuildConfig
import com.huelpocket.app.ui.components.BoldSpan
import com.huelpocket.app.ui.components.GlassCard
import com.huelpocket.app.ui.components.LinkSpan
import com.huelpocket.app.ui.components.LinkText
import com.huelpocket.app.ui.theme.UiTokens

/** ⚠️ 发布前把这里改成你自己的仓库地址 */
private const val REPO_URL = "https://github.com/acdsh4869/HUELPocket"

/**
 * 卡片内正文的统一样式：14sp + **22sp 行高**（1.57×）。
 *
 * 为什么单独定一份而不是直接用 `bodyMedium`：全局 `bodyMedium` 行高按 1.3× 给，
 * 在长段落里偏挤；这张页面的正文普遍 3–5 行，需要更松的行距才不糊成一团。
 * 字号仍取 `bodyMedium` 的 14sp，所以视觉层级不变，只是行距更透气。
 */
private val BodyLineHeight = 22.sp

/** 卡片内边距：统一归入 UiTokens 16dp 档位 */
private val CardPadding = UiTokens.Spacing.Lg

/** 同一卡片内相邻条目之间的默认间距 */
private val ItemGap = UiTokens.Spacing.Md

/** 致谢名单每条之间的间距，比常规更松 —— 这一段是「人」，需要独立成行 */
private val CreditGap = UiTokens.Spacing.Lg

/** 不同卡片之间的间距 */
private val CardGap = UiTokens.Spacing.Md

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    // 「用户须知」入口：随时可重看首启声明全文（viewOnly，不再要求勾选）
    var showNotice by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = UiTokens.Spacing.Lg),
            verticalArrangement = Arrangement.spacedBy(CardGap),
        ) {
            Spacer(Modifier.height(UiTokens.Spacing.Xs))

            GlassCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(CardPadding),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.Sm),
                ) {
                    Text("口袋财大 HUELPocket", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "为河南财经政法大学学生整理课表、专注与校园服务的个人工具。",
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AboutCard("非官方声明") {
                BulletItem("本应用为个人非官方项目，与河南财经政法大学无关；由个人开发者使用 AI 工具辅助制作。")
                BulletItem("数据来源于学校公开系统；教务密码仅在本机加密存储，用于会话失效时静默续登。")
                BulletItem("密码不会传输给本应用以外的第三方，也不会进入日志或云备份。")
                BulletItem("请使用学校账号登录；如学校系统策略变化，功能可能受影响。")
            }

            // 「数据与隐私」：原来是 7 条零散短句，现在按语义合并成 4 条。
            // 合并原则是「同一件事的几句话说完整」，不是硬凑字数 ——
            // 本地存储 / 无埋点 / 无云备份本来就属于同一逻辑，拆开反而让读者自己拼。
            AboutCard("数据与隐私") {
                BulletItem(
                    listOf(
                        "教务登录令牌与课表、专注记录等数据只保存在本机加密存储与本地数据库，",
                        BoldSpan("没有自建服务器"),
                        "，也不会上传或进入云备份。",
                    ),
                )
                BulletItem(
                    listOf(
                        "应用不含任何统计或埋点 SDK；",
                        BoldSpan("唯一的外部请求"),
                        "是访问学校各系统接口，以及匿名检查 GitHub 版本更新（不含个人信息）。",
                    ),
                )
                BulletItem("退出登录会清除本机令牌；卸载 App 会一并清掉所有本地数据。")
                BulletItem(
                    listOf(
                        "对学校系统只做只读查询，不选课、不退课、不充值、不抢座；",
                        "所有金额、成绩与课表数据以学校官方系统为准，本应用仅做展示。",
                        "诊断日志只保存在手机本地，仅在你主动导出时才会离开设备。",
                    ),
                )
            }

            // 「开源与致谢」：名单与「仓库信息」是两类信息，用分割线彻底隔开。
            AboutCard("开源与致谢", itemSpacing = CreditGap) {
                LinkText(
                    segments = listOf(
                        "感谢 ",
                        LinkSpan("ZZUPocket", "https://github.com/zzu-software/ZZUPocket"),
                        "（MIT License）开源项目原作者，本项目部分实现参考了其开源代码。",
                    ),
                )
                LinkText(
                    segments = listOf(
                        "感谢 ",
                        LinkSpan("baihejiangnan", "https://github.com/baihejiangnan"),
                        " 在 UI 设计上提供的帮助。",
                    ),
                )
                // 精简版：只保留「参考思路」与「无隶属 / 合作」两个核心信息。
                // 原版把「未复制代码、音频、图片、品牌资源」逐项列出，对读者是噪音。
                LinkText(
                    segments = listOf(
                        "感谢 ",
                        LinkSpan("择恩 Zeenzeen", "https://randomreminder.zeenzeen.com/"),
                        "《随机提示音》思路参考；本功能为独立本地实现，与择恩无隶属或合作关系。",
                    ),
                )
                LinkText(
                    segments = listOf(
                        "感谢华为终端有限公司提供 ",
                        BoldSpan("HarmonyOS Sans"),
                        " 字体，按原样打包未做修改（协议见 assets/licenses/HarmonyOS_Sans_LICENSE.txt）。",
                    ),
                )

                // 分割线把「致谢名单」和「仓库信息」切成两个视觉块；
                // 上下各留一点，让它自己成为一条呼吸线而不是紧贴文字。
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = UiTokens.Spacing.Xs),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                Text(
                    text = "本项目开源仓库",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinkText(
                    segments = listOf(LinkSpan("acdsh4869/HUELPocket", REPO_URL)),
                    style = bodyStyle(),
                )
            }

            AboutCard("用户须知") {
                TextButton(
                    onClick = { showNotice = true },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                ) {
                    Text("重新查看首次使用须知与免责声明")
                }
            }

            // 版本号单独一块，与上面卡片拉开，并在下面留出整页的底部余量
            Spacer(Modifier.height(UiTokens.Spacing.Sm))
            Text(
                text = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = UiTokens.Spacing.Xl),
            )
        }
    }

    if (showNotice) {
        FirstRunNotice(
            viewOnly = true,
            onAcknowledge = {},
            onDismiss = { showNotice = false },
        )
    }
}

/**
 * 一张卡片：标题 + 内容。
 *
 * [itemSpacing] 可覆写：致谢卡片用 [CreditGap] 而不是默认的 [ItemGap]，
 * 因为它内部是「人」的名单，需要比常规条目更松的节奏。
 */
@Composable
private fun AboutCard(
    title: String,
    itemSpacing: Dp = ItemGap,
    content: @Composable () -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(CardPadding),
            verticalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            content()
        }
    }
}

/**
 * 一条圆点列表项。
 *
 * 圆点用固定尺寸的 `Canvas` 画，而不是在文本前拼 `· ` ——
 * 拼字符的话，换行后第二行会顶到圆点下面，左右边缘对不齐；
 * 用 Row + 独立圆点列，多行文本的第二行会自然和第一行文字左对齐。
 */
@Composable
private fun BulletItem(text: String) {
    BulletRow { BodyText(text) }
}

/** 带加粗 / 链接片段的圆点项，`segments` 语义同 [LinkText] */
@Composable
private fun BulletItem(segments: List<Any>) {
    BulletRow { LinkText(segments = segments, style = bodyStyle()) }
}

@Composable
private fun BulletRow(content: @Composable () -> Unit) {
    // 颜色必须在组合期取好：Canvas 的 drawScope 不是 @Composable，读不到 MaterialTheme
    val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    Row(Modifier.fillMaxWidth()) {
        // 圆点：往下压 8dp 对准第一行文字的视觉中线（14sp 字 / 22sp 行高）
        Canvas(Modifier.padding(top = UiTokens.Spacing.Sm).size(UiTokens.Spacing.Xs)) {
            drawCircle(color = dotColor, radius = size.minDimension / 2f)
        }
        Spacer(Modifier.width(UiTokens.Spacing.Sm))
        Column(Modifier.weight(1f)) { content() }
    }
}

/** 卡片正文统一样式：14sp + 22sp 行高 */
@Composable
private fun bodyStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(lineHeight = BodyLineHeight)

@Composable
private fun BodyText(text: String) {
    Text(
        text = text,
        style = bodyStyle(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
