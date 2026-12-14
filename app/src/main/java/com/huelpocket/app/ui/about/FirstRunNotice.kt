package com.huelpocket.app.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.huelpocket.app.ui.components.LinkSpan
import com.huelpocket.app.ui.components.LinkText
import com.huelpocket.app.ui.theme.HarmonySans

/**
 * 用户须知与免责声明的持久化标记。
 *
 * 只记「读过没有」，不记任何内容；卸载 App 后重置。
 */
object FirstRunNoticePrefs {
    private const val ACK_KEY = "first_run_ack_v1"

    fun acknowledged(context: android.content.Context): Boolean =
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .getBoolean(ACK_KEY, false)

    fun setAcknowledged(context: android.content.Context) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean(ACK_KEY, true).apply()
    }

    private const val PREFS = "first_run_notice"
}

/**
 * 条款式长文：**标题 16sp 加粗、正文 14sp 次级色、行高 1.5 倍**。
 *
 * 标题字号用 16sp 而不是直接套 `titleSmall`(15sp)：这份文本是法律口径的条款，
 * 标题需要比正文（14sp）有明确一级差，15sp 差得太少、读起来会糊成一片。
 * 行高按 1.5× 手算（16→24、14→21），与全局字号层级的行高口径一致。
 */
private val NoticeTitleStyle = TextStyle(
    fontFamily = HarmonySans,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.1.sp,
)

/** 一条条款：标题 + 正文。正文可以是纯文本，也可以带内联链接。 */
private data class NoticeClause(
    val title: String,
    /** 正文分段；纯 String 段直接显示，[LinkSpan] 段渲染成主题色可点文本 */
    val body: List<Any>,
)

/** 免责声明的七条正文。集中成数据，UI 只负责渲染。 */
private val NOTICE_CLAUSES: List<NoticeClause> = listOf(
    NoticeClause(
        title = "一、非官方声明",
        body = listOf(
            "本应用为个人非官方工具，与河南财经政法大学及其部门、胖乖生活等第三方均无隶属或合作关系，" +
                "亦未获官方授权。校名仅用于标识服务对象学校，由个人开发者借助 AI 工具制作。",
        ),
    ),
    NoticeClause(
        title = "二、账号与安全",
        body = listOf(
            "登录需要你的统一身份认证（教务）密码。密码仅加密保存在手机本地，不上传任何服务器，" +
                "也不会进入云备份与换机迁移。请自行评估在第三方工具中输入学校账号密码的风险。",
        ),
    ),
    NoticeClause(
        title = "三、数据与隐私",
        body = listOf(
            "课表、专注、一卡通等数据保存在手机本地，不含任何统计或埋点 SDK；" +
                "外部网络请求仅用于访问学校相关系统接口及匿名检查 GitHub 版本更新（不含个人信息）；" +
                "诊断日志默认保存在本地，仅在你主动导出或分享时才会离开设备。",
        ),
    ),
    NoticeClause(
        title = "四、功能边界",
        body = listOf(
            "本应用对学校系统仅做只读查询与展示，不会替你选课、退课、充值或抢座。" +
                "学校系统改版或接口调整可能导致部分功能随时不可用，一切信息请以学校官方渠道为准。",
        ),
    ),
    NoticeClause(
        title = "五、支付",
        body = listOf(
            "洗衣机付款会跳转至胖乖生活官方收银台完成，本应用不经手任何资金，请核对金额后再支付。",
        ),
    ),
    NoticeClause(
        title = "六、下载渠道",
        body = listOf(
            "请仅通过以下两个官方渠道下载本应用：\n" +
                "① 本项目官方开源仓库（",
            LinkSpan("acdsh4869/HUELPocket", "https://github.com/acdsh4869/HUELPocket"),
            " 的 Releases 页面）；\n" +
                "② 官方发布的国内高速直链镜像（具体地址以官方开源仓库 Releases 内的说明为准）。\n" +
                "除上述渠道外，从其他网盘、群文件、二手市场等处获取的安装包可能存在被篡改的风险，" +
                "若因此导致账号、密码或个人信息泄露，由篡改者与传播渠道负责，与本项目无关。" +
                "安装前建议核对版本号与更新说明是否与官方渠道一致。",
        ),
    ),
    NoticeClause(
        title = "七、免责范围",
        body = listOf(
            "本应用按“现状”提供，不对服务的持续可用性、实时性或数据绝对准确性作任何保证。" +
                "因学校系统调整、网络环境、设备兼容性或操作不当等引起的问题，开发者不承担相应责任，" +
                "请合理安排重要事务。",
        ),
    ),
)

/**
 * 首次使用须知与免责声明。
 *
 * [viewOnly] = true 时从「关于」页重看，只给「我知道了」，不再要求勾选；
 * false 时是首启强制阅读，必须勾选后才能「开始使用」。
 *
 * 正文用 `LazyColumn`：七条条款在 14sp 下远超一屏，`Column + verticalScroll`
 * 会把全部内容一次性组合完；条款以后还会增补，用惰性列表更稳妥。
 */
@Composable
fun FirstRunNotice(
    viewOnly: Boolean,
    onAcknowledge: () -> Unit,
    onDismiss: () -> Unit,
) {
    var checked by remember { mutableStateOf(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Text(
                text = "用户须知与免责声明",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(NOTICE_CLAUSES) { clause ->
                    NoticeSection(clause)
                }
            }

            if (viewOnly) {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                ) {
                    Text("我知道了")
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { checked = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                    Text(
                        "我已知悉并理解上述内容",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Button(
                    onClick = onAcknowledge,
                    enabled = checked,
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 16.dp),
                ) {
                    Text("开始使用")
                }
            }
        }
    }
}

@Composable
private fun NoticeSection(clause: NoticeClause) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = clause.title, style = NoticeTitleStyle)
        // 正文可能含内联链接，统一走 LinkText；纯文本时它等价于一个普通 Text
        LinkText(
            segments = clause.body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
