package com.huelpocket.app.ui.web

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.huelpocket.app.core.AppGraph
import com.huelpocket.app.data.auth.resolveEffectiveCasCredentials
import com.huelpocket.glassui.GlassTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 支持「一键填入本机加密凭证」的校内 WebView 登录站点。
 *
 * 注意：一卡通官方 H5 的密码框使用图片乱序安全键盘，不能直接通过 JS 改明文密码，
 * 因此 `CARD` 仅填入明文学号（[supportsPasswordFill] = false），避免破坏官方安全键盘映射。
 */
internal enum class WebAutofillSite(
    val displayName: String,
    val supportsPasswordFill: Boolean,
) {
    EAS("教务登录", supportsPasswordFill = true),
    CAS("统一身份认证", supportsPasswordFill = true),
    CAMPUS_PAY("校园缴费", supportsPasswordFill = true),
    CARD("一卡通登录", supportsPasswordFill = false),
}

/**
 * 识别当前 WebView URL 是否处于已知校园登录页（纯函数，可单测）。
 */
internal fun detectAutofillSite(url: String?): WebAutofillSite? {
    if (url.isNullOrBlank()) return null
    val lower = url.lowercase()
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
    val host = lower.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':')
    return when {
        host == "xk.huel.edu.cn" && lower.contains("login_slogin.html") -> WebAutofillSite.EAS
        host == "cas.huel.edu.cn" && lower.contains("/cas/login") -> WebAutofillSite.CAS
        host == "cwcsf.huel.edu.cn" && (lower.contains("/login") || lower.contains("#/login")) -> WebAutofillSite.CAMPUS_PAY
        host == "yktwx2.huel.edu.cn" && lower.contains("/plat/login") -> WebAutofillSite.CARD
        else -> null
    }
}

/**
 * 账号脱敏展示：保留前 4 位与后 2 位（短串同样安全打码），绝不把完整学号/手机号铺在提示条上。
 */
internal fun maskAccount(account: String): String {
    val clean = account.trim()
    if (clean.isEmpty()) return ""
    if (clean.length <= 4) return clean.first() + "***"
    if (clean.length <= 6) return clean.take(2) + "***" + clean.takeLast(1)
    return clean.take(4) + "***" + clean.takeLast(2)
}

/**
 * 把任意账号/密码安全转义为单引号 JS 字符串字面量内容，防止引号、反斜杠、换行或尖括号注入。
 */
internal fun escapeJsString(raw: String): String = buildString(raw.length + 8) {
    raw.forEach { ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '\'' -> append("\\'")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '<' -> append("\\u003C")
            '>' -> append("\\u003E")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> append(ch)
        }
    }
}

/**
 * 构造框架无关的表单一键填入 JS（兼容 Vue2 / Vant / 原生表单 / CAS / 正方教务）。
 *
 * 只填表单、绝不自动点提交：遇验证码或安全键盘时由用户确认后再提交，避免误触锁号。
 * 返回 `'u1p1'` / `'u1p0'` / `'u0p0'` 供原生侧弹准确提示。
 */
internal fun buildAutofillJs(
    site: WebAutofillSite,
    username: String,
    password: String,
): String {
    val safeUser = escapeJsString(username)
    val safePass = if (site.supportsPasswordFill) escapeJsString(password) else ""
    val userSelectors = when (site) {
        WebAutofillSite.EAS -> "['#yhm','input[name=\"yhm\"]','input[type=\"text\"]']"
        WebAutofillSite.CAS -> "['#username','input[name=\"username\"]','input[placeholder*=\"学号\"]','input[type=\"text\"]']"
        WebAutofillSite.CAMPUS_PAY -> "['#username','input[name=\"username\"]','input[placeholder*=\"学号\"]','input[type=\"text\"]','input[type=\"tel\"]']"
        WebAutofillSite.CARD -> "['input[placeholder*=\"学号\"]','input[placeholder*=\"账号\"]','input[name=\"username\"]','input[type=\"text\"]','input[type=\"tel\"]']"
    }
    val passSelectors = when (site) {
        WebAutofillSite.EAS -> "['#mm','input[name=\"mm\"]','input[type=\"password\"]']"
        WebAutofillSite.CAS -> "['#password','input[name=\"password\"]','input[type=\"password\"]']"
        WebAutofillSite.CAMPUS_PAY -> "['#password','input[name=\"password\"]','input[type=\"password\"]']"
        WebAutofillSite.CARD -> "[]"
    }
    return """
        (function(){
          function isVis(el){
            if (!el || el.disabled || el.readOnly) return false;
            if (el.type === 'hidden') return false;
            var r = el.getBoundingClientRect();
            return r.width > 0 && r.height > 0;
          }
          function findFirst(sels){
            for (var i = 0; i < sels.length; i++) {
              var nodes = document.querySelectorAll(sels[i]);
              for (var j = 0; j < nodes.length; j++) {
                var el = nodes[j];
                var hint = ((el.name || '') + (el.id || '') + (el.placeholder || '')).toLowerCase();
                if (hint.indexOf('yzm') >= 0 || hint.indexOf('captcha') >= 0 || hint.indexOf('验证') >= 0) continue;
                if (isVis(el)) return el;
              }
            }
            return null;
          }
          function setVal(el, val){
            if (!el || !val) return false;
            var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
            if (setter && setter.set) {
              setter.set.call(el, val);
            } else {
              el.value = val;
            }
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
            return true;
          }
          try {
            var uEl = findFirst($userSelectors);
            var pEl = findFirst($passSelectors);
            var uOk = setVal(uEl, '$safeUser');
            var pOk = setVal(pEl, '$safePass');
            return (uOk ? 'u1' : 'u0') + (pOk ? 'p1' : 'p0');
          } catch (e) {
            return 'u0p0';
          }
        })()
    """.trimIndent()
}

/**
 * 解析 [buildAutofillJs] 的回执文案，给出对用户友好的反馈（纯函数，可单测）。
 */
internal fun autofillFeedbackMessage(site: WebAutofillSite, rawResult: String?): String {
    val clean = rawResult?.trim()?.removeSurrounding("\"") ?: ""
    val userFilled = clean.contains("u1")
    val passFilled = clean.contains("p1")
    return when {
        userFilled && passFilled -> "已填入账号和密码（如有验证码请手动输入）"
        userFilled && !site.supportsPasswordFill -> "已填入账号，请通过页面安全键盘输入密码"
        userFilled -> "已填入账号，请核对密码后登录"
        else -> "当前页面尚未加载出输入框，可稍后再点一次"
    }
}

/**
 * 在 IO 线程读取当前站点对应的一键填入本机加密凭证。
 *
 * 优先级：
 *  - `EAS`：教务 [RefreshCredentialVault]；
 *  - `CAS` / `CAMPUS_PAY`：统一认证配置（默认与教务共用，关闭开关后使用单独保存的 CAS 凭证）；
 *  - `CARD`：一卡通独立保存的学号 → 教务已存学号 → TokenStore 账号（密码栏不注入，交给官方安全键盘）。
 */
internal suspend fun loadAutofillCredentialsFor(site: WebAutofillSite): Pair<String, String>? =
    withContext(Dispatchers.IO) {
        when (site) {
            WebAutofillSite.EAS -> AppGraph.refreshCredentialVault.read()
            WebAutofillSite.CAS, WebAutofillSite.CAMPUS_PAY -> resolveEffectiveCasCredentials(
                campus = AppGraph.campusCredentialVault.read(),
                easCredentials = AppGraph.refreshCredentialVault.read(),
            )
            WebAutofillSite.CARD -> {
                val account = AppGraph.cardCredentialVault.readSavedAccount()
                    ?: AppGraph.refreshCredentialVault.read()?.first?.takeIf { it.isNotBlank() }
                    ?: AppGraph.tokenStore.zfAccount?.takeIf { it.isNotBlank() }
                account?.let { it to "" }
            }
        }
    }

/**
 * WebView 登录页顶部轻量「一键填入」胶囊条。
 *
 * 全部色值取自 `MaterialTheme.colorScheme` 与 [GlassTheme.isDark]，随 13 套调色盘 × 深浅色自动适配。
 */
@Composable
internal fun WebAutofillBanner(
    visible: Boolean,
    site: WebAutofillSite?,
    account: String?,
    onFillClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && site != null && !account.isNullOrBlank(),
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier,
    ) {
        val currentSite = site ?: return@AnimatedVisibility
        val masked = maskAccount(account.orEmpty())
        val scheme = MaterialTheme.colorScheme
        val dark = GlassTheme.isDark
        val shape = RoundedCornerShape(14.dp)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(scheme.primaryContainer.copy(alpha = if (dark) 0.42f else 0.56f))
                .border(
                    width = 1.dp,
                    color = scheme.primary.copy(alpha = if (dark) 0.34f else 0.24f),
                    shape = shape,
                )
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Key,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "${currentSite.displayName} · $masked",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(scheme.primary)
                    .clickable(onClick = onFillClick)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (currentSite.supportsPasswordFill) "一键填入" else "填入账号",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = scheme.onPrimary,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(2.dp))
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "隐藏填入提示",
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
