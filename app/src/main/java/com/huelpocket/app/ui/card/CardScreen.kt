package com.huelpocket.app.ui.card

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.ecard.SynjonesClient
import com.huelpocket.glassui.GlassButton
import com.huelpocket.glassui.GlassButtonStyle
import com.huelpocket.glassui.GlassTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

data class CardUiState(
    val loading: Boolean = false,
    val balanceYuan: Double? = null,
    val cardName: String = "",
    val account: String = "",
    val expiredDate: String? = null,
    val lost: Boolean = false,
    /** 最近一次**成功查询**的时刻（「更新于 HH:mm」的来源；缓存态=缓存时间） */
    val updatedAt: Long? = null,
    /** true = 当前展示的是上次缓存，接口本次未成功（标注「数据可能延迟」） */
    val fromCache: Boolean = false,
    /** true = 本次查询失败（有缓存时仍展示缓存数据） */
    val lastQueryFailed: Boolean = false,
    val message: String? = null,
    /** true = 无 token / token 失效（去官方页登录一次的引导态） */
    val needsRelogin: Boolean = false,
)

/**
 * 一卡通（新中中新平台）数据表的业务层。
 *
 * **方案（2026-10-29 简化）**：App 不实现登录协议、不保存密码——
 * 只回收官方 WebView 页面登录后的会话 token（adoptWebViewToken）。
 * 唯一直连业务接口 = 余额（queryCard，只读）+ 只读侦察大厅应用列表定位电费入口。
 * token 失效 → 清 token → 数据表出引导卡「去官方页登录一次」；无任何静默重登。
 * 查询成功落盘缓存，失败时展示缓存并标注延迟。
 */
class CardViewModel : ViewModel() {

    private val vault = AppGraph.cardCredentialVault
    private val client = SynjonesClient()

    /** 内存镜像的一卡通令牌：避免 currentToken() / adoptWebViewToken() 在主线程触发 EncryptedSharedPreferences */
    @Volatile
    private var cachedToken: String? = null

    private val _state = MutableStateFlow(CardUiState())
    val state: StateFlow<CardUiState> = _state.asStateFlow()

    init {
        // 冷启动先在 IO 预热缓存与加密令牌，再静默联网刷新，避免阻塞主线程
        viewModelScope.launch {
            cachedToken = withContext(Dispatchers.IO) { vault.readSession()?.accessToken }
            AppGraph.cardBalanceStore.latest()?.let { cached ->
                if (_state.value.balanceYuan == null) {
                    val info = parseCachedInfo(cached.infoJson)
                    _state.value = _state.value.copy(
                        balanceYuan = cached.yuan,
                        cardName = info?.get("name") ?: "",
                        account = info?.get("account") ?: "",
                        expiredDate = info?.get("expdate")?.takeIf { it.isNotBlank() },
                        lost = info?.get("lost") == "1",
                        updatedAt = cached.at,
                        fromCache = true,
                    )
                }
            }
            refresh()
        }
    }

    private fun parseCachedInfo(json: String?): Map<String, String>? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = AppGraph.json.parseToJsonElement(json)
                as? kotlinx.serialization.json.JsonObject
            obj?.mapValues { (_, v) ->
                (v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
            }
        }.getOrNull()
    }

    /** 带 token 执行查询；401/失效 → 清 token（数据表转为引导态），不再有任何重登 */
    private suspend fun <T> withSession(
        block: suspend (String) -> SynjonesClient.CardResult2<T>,
    ): SynjonesClient.CardResult2<T> {
        val session = withContext(Dispatchers.IO) { vault.readSession() }
            // 不能回 Failed("未登录")：那串会被当作错误消息渲染在展开区，
            // 与分组摘要的「未登录」同屏重复。改用专门的 Unauthorized，
            // 它只置 needsRelogin，不写 message。
            ?: run {
                cachedToken = null
                return SynjonesClient.CardResult2.Unauthorized
            }
        cachedToken = session.accessToken
        val result = block(session.accessToken)
        if (result is SynjonesClient.CardResult2.Unauthorized) {
            cachedToken = null
            withContext(Dispatchers.IO) { vault.clearSession() }
        }
        return result
    }

    /**
     * 采纳官方 WebView 页面里登录得到的 token（「官方页登录一次，数据表免登」）。
     * token 为 JWT（实测 dump：ss:access_token = eyJhbG…585ch）——直接解出 exp
     * 作为过期时间，不再按 2 小时保守估计（避免提前静默重登转圈）。
     */
    /**
     * 采纳官方页 token。返回值语义（LifeScreen 据此决定是否弹「已同步」+返回）：
     * - true = 采纳了**新的且未过期**的 token（已落库）——只有这时才提示并返回数据表；
     * - false = token 为空 / 与库中相同 / 已过期——什么也不做，用户继续留在官方页。
     *   （池化 WebView 的 sessionStorage 长期保留旧 token，每次进官方页第一秒就会
     *    触发一次回收；不区分新旧就会「一进页面就闪回数据表」——缺陷1实锤根因）
     */
    fun adoptWebViewToken(token: String): Boolean {
        if (token.isBlank()) return false
        if (cachedToken == token) return false
        val expires = jwtExpiresInSeconds(token) ?: 0L
        if (expires <= 0) return false // 已过期的 token 不采纳
        cachedToken = token
        viewModelScope.launch {
            android.util.Log.i(
                "HUELPocket",
                "官方页 token 已回收（JWT exp 距今 ${expires / 3600}h${expires % 3600 / 60}m）",
            )
            // EncryptedSharedPreferences 写入重：落 IO 线程，不占主线程
            withContext(Dispatchers.IO) {
                vault.saveSession(token, expires)
            }
            _state.value = _state.value.copy(needsRelogin = false, message = null)
            refresh()
        }
        return true
    }

    /** JWT payload 里的 exp（秒级时间戳）→ 距今秒数；解析失败返回 null */
    private fun jwtExpiresInSeconds(token: String): Long? = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return null
        val json = String(java.util.Base64.getUrlDecoder().decode(payload), Charsets.UTF_8)
        val exp = AppGraph.json.parseToJsonElement(json)
            .let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("exp")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() }
            ?: return null
        exp - System.currentTimeMillis() / 1000L
    }.getOrNull()

    /** 当前有效 token（供官方页 URL 免登参数用）；只读内存镜像，不阻塞主线程 */
    fun currentToken(): String? = cachedToken

    /** 手动刷新频控（30 秒最小间隔） */
    private var lastManualRefreshAt = 0L

    /** 拉余额；随后只读侦察电费应用入口（与余额同一次刷新动作内一起更新）。401 → 静默重登一次 → 重试 */
    fun refresh() {
        if (_state.value.loading) return
        val now = System.currentTimeMillis()
        if (now - lastManualRefreshAt < 30_000L && _state.value.balanceYuan != null && !_state.value.fromCache) {
            _state.value = _state.value.copy(message = "刚刷新过，稍后再试")
            return
        }
        lastManualRefreshAt = now
        _state.value = _state.value.copy(loading = true, message = null, lastQueryFailed = false)
        viewModelScope.launch {
            // 未登录时不发请求、也不写任何 message：在 IO 线程读取加密会话
            val session = withContext(Dispatchers.IO) { vault.readSession() }
            cachedToken = session?.accessToken
            if (session == null) {
                _state.value = _state.value.copy(
                    loading = false,
                    needsRelogin = false,
                    lastQueryFailed = false,
                    message = null,
                )
                return@launch
            }
            val result = withSession { token -> client.queryCard(token).toGeneric() }
            when (result) {
                is SynjonesClient.CardResult2.Success -> {
                    val info = result.value
                    val at = System.currentTimeMillis()
                    _state.value = _state.value.copy(
                        loading = false,
                        balanceYuan = info.balanceYuan,
                        cardName = info.name,
                        account = info.account,
                        expiredDate = info.expiredDate,
                        lost = info.lost,
                        updatedAt = at,
                        fromCache = false,
                        lastQueryFailed = false,
                        needsRelogin = false,
                    )
                    // 成功数据落盘（余额给冷启动/桌面组件用；补充信息 JSON 供缓存态完整还原）
                    runCatching {
                        val infoJson = AppGraph.json.encodeToString(
                            mapOf(
                                "name" to info.name,
                                "account" to info.account,
                                "expdate" to (info.expiredDate ?: ""),
                                "lost" to if (info.lost) "1" else "0",
                            ),
                        )
                        AppGraph.cardBalanceStore.save(info.balanceYuan, at, infoJson)
                    }
                }
                is SynjonesClient.CardResult2.Unauthorized -> {
                    _state.value = _state.value.copy(
                        loading = false,
                        needsRelogin = true,
                        lastQueryFailed = true,
                        message = "登录已过期，且自动续期未成功；请重新登录。",
                    )
                }
                is SynjonesClient.CardResult2.Failed -> {
                    _state.value = _state.value.copy(
                        loading = false,
                        lastQueryFailed = true,
                        message = result.message,
                    )
                }
            }
        }
    }

    private fun SynjonesClient.CardResult.toGeneric(): SynjonesClient.CardResult2<SynjonesClient.CardInfo> =
        when (this) {
            is SynjonesClient.CardResult.Success -> SynjonesClient.CardResult2.Success(info)
            SynjonesClient.CardResult.Unauthorized -> SynjonesClient.CardResult2.Unauthorized
            is SynjonesClient.CardResult.Failed -> SynjonesClient.CardResult2.Failed(message)
        }

    /** 清除会话（设置页/引导卡用）：只清 token，不动缓存余额 */
    fun clearSession() {
        cachedToken = null
        // 主动退出不是「过期」：needsRelogin 只在服务端真返回 401 时才置 true，
        // 否则分组摘要会把「从未登录 / 刚退出」错报成「登录已过期」
        _state.value = _state.value.copy(needsRelogin = false, message = null)
        viewModelScope.launch(Dispatchers.IO) {
            vault.clearSession()
        }
    }
}

/** 卡状态行的取值：已挂失 > 已过期 > 正常 */
internal fun cardStatusText(expiredDate: String?, lost: Boolean): String = when {
    lost -> "已挂失"
    expiredDate?.takeIf { it.isNotBlank() }?.let { isExpiredDate(it) } == true -> "已过期"
    else -> "正常"
}

/**
 * 卡状态的**展示语义**（纯枚举，不碰 Compose）：决定圆点与胶囊用哪套语义色。
 *
 * 与 [cardStatusText] 一一对应，抽出来是为了能单测配色分支、也让 UI 侧不再拼字符串比较。
 */
internal enum class CardVisualStatus {
    /** 正常使用中 */
    NORMAL,

    /** 已过期（expdate 已到/已过） */
    EXPIRED,

    /** 已挂失 */
    LOST,
}

/**
 * 由原始字段算出展示语义（纯函数，单测友好）。
 *
 * 优先级与 [cardStatusText] 严格一致：已挂失 > 已过期 > 正常。
 */
internal fun cardVisualStatusOf(expiredDate: String?, lost: Boolean): CardVisualStatus = when {
    lost -> CardVisualStatus.LOST
    expiredDate?.takeIf { it.isNotBlank() }?.let { isExpiredDate(it) } == true -> CardVisualStatus.EXPIRED
    else -> CardVisualStatus.NORMAL
}

/** expdate 形如 2027-09-01 / 20270901，宽松解析到「天」级别比较 */
private fun isExpiredDate(expdate: String): Boolean = runCatching {
    val digits = expdate.filter { it.isDigit() }
    val normalized = when (digits.length) {
        8 -> "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}"
        else -> expdate
    }
    !LocalDate.parse(normalized.take(10)).isAfter(LocalDate.now())
}.getOrDefault(false)

/**
 * 一卡通分组的展开区（生活页手风琴的内容）。
 *
 * 只画「行」，不画卡片：分组外壳、标题行与分隔线由生活页负责，
 * 组内不再堆叠多张同权重的 GlassCard。
 *
 * 三态齐全：加载中进度；无 token / 会话失效 → 引导去官方页登录一次（App 内无登录表单）；
 * 有数据（含缓存）→ 余额 / 卡状态（纯展示的语义色胶囊）
 * + 缓存与失败标注 + 重试。有效期不再占一行（expiredDate 仍参与卡状态计算）。
 * 金额只读展示 —— 充值/缴费/挂失一律走「进入官方页面」整行。
 * 下拉刷新由宿主（生活页）的 PullToRefreshBox 承担，这里只渲染内容。
 */
@Composable
fun LifeCardSection(
    vm: CardViewModel,
    onOpenWeb: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxWidth()) {
        when {
            state.loading && state.balanceYuan == null -> Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }

            state.balanceYuan == null -> Column(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (state.needsRelogin) "会话已过期，去官方页登录一次即可同步。"
                    else "首次使用请去官方页登录一次，之后自动同步余额。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GlassTheme.colors.textSecondary,
                )
                GlassButton(
                    onClick = onOpenWeb,
                    style = GlassButtonStyle.Prominent,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("去官方页登录") }
            }

            else -> {
                // 表头：项目 | 更新于 HH:mm + 刷新图标
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "项目",
                        style = MaterialTheme.typography.labelMedium,
                        color = GlassTheme.colors.textTertiary,
                        modifier = Modifier.weight(1f),
                    )
                    val updated = state.updatedAt?.let {
                        "更新于 " + DateTimeFormatter.ofPattern("HH:mm")
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.ofEpochMilli(it))
                    } ?: ""
                    Text(
                        updated,
                        style = MaterialTheme.typography.labelSmall,
                        color = GlassTheme.colors.textTertiary,
                    )
                    IconButton(onClick = { vm.refresh() }, enabled = !state.loading) {
                        if (state.loading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "刷新",
                                tint = GlassTheme.colors.textSecondary,
                            )
                        }
                    }
                }
                TableDivider()
                TableRow("一卡通余额", "¥ %.2f".format(state.balanceYuan))
                TableDivider()
                // 卡状态纯展示行：只显示标签 + 语义色圆点 + 胶囊，右侧不再挂「清除登录」图标
                // （那个图标没有视觉反馈、语义模糊；CardViewModel.clearSession() 保留给设置页/引导卡用）
                CardStatusRow(
                    label = "卡状态",
                    status = cardVisualStatusOf(state.expiredDate, state.lost),
                )
                // 表脚：缓存标注 / 会话失效 / 失败重试（清除登录已上移到卡状态行）
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (state.needsRelogin) {
                        // 会话失效优先：只留一行，避免与缓存提示叠成两行重复
                        Text(
                            "登录已过期，当前显示缓存数据",
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassTheme.colors.textSecondary,
                        )
                    } else if (state.fromCache) {
                        Text(
                            "数据可能延迟",
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassTheme.colors.textTertiary,
                        )
                    }
                    if (state.lastQueryFailed && !state.needsRelogin) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                state.message ?: "查询失败",
                                style = MaterialTheme.typography.bodySmall,
                                color = GlassTheme.colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { vm.refresh() },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                            ) { Text("重试") }
                        }
                    }
                }
            }
        }

        state.message?.takeIf { !state.lastQueryFailed || state.balanceYuan == null }?.let {
            Text(
                it,
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = GlassTheme.colors.textSecondary,
            )
        }

        // 官方入口：展开区里唯一的一整行跳转；
        // 无数据的引导态已由上方 Prominent 按钮承担，这里不重复出现两个入口
        if (state.balanceYuan != null) {
            TableDivider()
            NavRow(Icons.Filled.Language, "进入官方页面", onOpenWeb)
        }
    }
}

/** 跳转行：小图标 + 整行可点，右侧「›」= 进入新页面（与「▶/▾」的展开语义严格分开）。 */
@Composable
private fun NavRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryIcon(icon)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = GlassTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Text(
            "›",
            style = MaterialTheme.typography.titleMedium,
            color = GlassTheme.colors.textTertiary,
        )
    }
}

/**
 * 卡状态行：纯展示语义组件。
 *
 * 左「标签」右「状态胶囊」——胶囊 = 语义色圆点 + 低透明度同色底 + 清晰文字，
 * 三个状态各用一套 [GlassTheme.colors] 语义色（禁止硬编码色值）：
 *  · 正常 → [GlassTheme.colors.positive]（语义绿）
 *  · 已过期 → 警告色：glass-ui 目前没有 warning token，取 [MaterialTheme.colorScheme.tertiary]
 *  · 已挂失 → [GlassTheme.colors.danger]（警示红）
 *
 * 文字一律用 [GlassTheme.colors.textPrimary]（不直接拿语义色当正文色）：
 * 浅色模式下正绿/警告橙在白玻璃上做小字号正文对比度不够，深色模式下同样偏刺眼；
 * 把语义色只用在圆点与 14% 底上，文字保持一级色 → 浅色与深色模式都可读。
 */
@Composable
private fun CardStatusRow(label: String, status: CardVisualStatus) {
    val accent = when (status) {
        CardVisualStatus.NORMAL -> GlassTheme.colors.positive
        CardVisualStatus.EXPIRED -> MaterialTheme.colorScheme.tertiary
        CardVisualStatus.LOST -> GlassTheme.colors.danger
    }
    val text = when (status) {
        CardVisualStatus.NORMAL -> "正常"
        CardVisualStatus.EXPIRED -> "已过期"
        CardVisualStatus.LOST -> "已挂失"
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = GlassTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(accent.copy(alpha = 0.14f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 圆点：实心语义色，作为状态的第一眼识别锚点
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = GlassTheme.colors.textPrimary,
            )
        }
    }
}

/** 学习页 EntryRow 同款小图标：24dp 画布 + 20dp 墨迹、accent 着色、纯装饰（不给 contentDescription）。 */
@Composable
internal fun EntryIcon(icon: ImageVector) {
    // 与 CampusScreen 的 Entry 同一套：Material 图标墨迹在 24dp 框内本就大小不一，
    // 固定画布才能让不同分组的图标左边缘与重心看起来一致
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Icon(
            icon,
            contentDescription = null,
            tint = GlassTheme.colors.accent,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 数据表行：左标签、右取值，纯展示（跳转类条目一律走 [NavRow]，箭头语义不混用）。 */
@Composable
private fun TableRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = GlassTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = GlassTheme.colors.textPrimary,
        )
    }
}

@Composable
private fun TableDivider() {
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .height(0.5.dp)
            .background(GlassTheme.colors.textTertiary.copy(alpha = 0.25f)),
    )
}
