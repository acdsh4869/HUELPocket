package com.huelpocket.app.core.crypto

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * [openWithRetryAndRecovery] 的三级恢复策略回归。
 *
 * 这层逻辑的价值全在「能不动就不动」：一次瞬时抖动如果被当成文件损坏，
 * 用户会莫名丢登录态。所以下面每个用例都在数 `deleteCalls` / `resetKeyCalls`。
 */
class EncryptedPrefsRecoveryTest {

    /** 记录删除 / 重置次数的最小测试替身。 */
    private class Recorder {
        var deleteCalls = 0
        var resetKeyCalls = 0
        val retryFailures = mutableListOf<Int>()
        val slept = mutableListOf<Long>()
        var fileRecoveryCalls = 0
        var masterKeyResetCalls = 0

        fun <T> run(open: () -> T): T = openWithRetryAndRecovery(
            open = open,
            deleteTargetFile = { deleteCalls++ },
            resetMasterKey = { resetKeyCalls++ },
            retryDelaysMs = longArrayOf(120L, 250L),
            sleep = { slept += it },
            onRetryFailure = { attempt, _ -> retryFailures += attempt },
            onFileRecovery = { fileRecoveryCalls++ },
            onMasterKeyReset = { masterKeyResetCalls++ },
        )
    }

    // ── 阶段 1：无损重试 ──────────────────────────────────────────────

    @Test
    fun firstOpenSucceeds_noRetryNoDeleteNoReset() {
        val recorder = Recorder()
        val result = recorder.run { "prefs" }

        assertEquals("首次成功应原样返回", "prefs", result)
        assertEquals("首次成功不该删文件", 0, recorder.deleteCalls)
        assertEquals("首次成功不该重置 MasterKey", 0, recorder.resetKeyCalls)
        assertTrue("首次成功不该记录重试", recorder.retryFailures.isEmpty())
        assertTrue("首次成功不该 sleep", recorder.slept.isEmpty())
        assertEquals("首次成功不该走文件恢复", 0, recorder.fileRecoveryCalls)
        assertEquals("首次成功不该走 MasterKey 重置", 0, recorder.masterKeyResetCalls)
    }

    @Test
    fun transientGeneralSecurityException_retriesOnceThenSucceeds_fileKept() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            if (calls == 1) throw GeneralSecurityException("keystore 瞬时失败")
            "prefs"
        }

        assertEquals("重试 1 次后应成功", "prefs", result)
        assertEquals("共尝试 2 次", 2, calls)
        assertEquals("无损重试不能删文件", 0, recorder.deleteCalls)
        assertEquals("无损重试不能重置 MasterKey", 0, recorder.resetKeyCalls)
        assertEquals("重试 1 次应等待 1 次", listOf(120L), recorder.slept)
    }

    @Test
    fun transientIoException_retriesTwiceThenSucceeds_fileKept() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            if (calls <= 2) throw IOException("xml 读一半失败")
            "prefs"
        }

        assertEquals("重试 2 次后应成功", "prefs", result)
        assertEquals("共尝试 3 次", 3, calls)
        assertEquals("无损重试不能删文件", 0, recorder.deleteCalls)
        assertEquals("无损重试不能重置 MasterKey", 0, recorder.resetKeyCalls)
        assertEquals("应按配置的延迟等待", listOf(120L, 250L), recorder.slept)
    }

    @Test
    fun providerExceptionWrappedInRuntimeException_isStillRecoverable() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            if (calls == 1) {
                throw RuntimeException("包装一层", ProviderException("Provider 挂了"))
            }
            "prefs"
        }

        assertEquals("cause 链上的 ProviderException 应触发重试", "prefs", result)
        assertEquals("无损重试不能删文件", 0, recorder.deleteCalls)
        assertEquals("无损重试不能重置 MasterKey", 0, recorder.resetKeyCalls)
    }

    // ── 阶段 2：只重建目标文件 ────────────────────────────────────────

    @Test
    fun permanentFileCorruption_rebuildsOnlyTargetFile_neverResetsMasterKey() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            // 前 3 次（阶段 1 全部尝试）失败；删文件后第 4 次成功
            if (calls <= 3) throw GeneralSecurityException("密文文件损坏")
            "prefs"
        }

        assertEquals("重建文件后应成功", "prefs", result)
        assertEquals("只应删除目标文件 1 次", 1, recorder.deleteCalls)
        assertEquals("绝不重置共享 MasterKey", 0, recorder.resetKeyCalls)
        assertEquals("应进入文件恢复分支", 1, recorder.fileRecoveryCalls)
        assertEquals("不应进入 MasterKey 重置分支", 0, recorder.masterKeyResetCalls)
    }

    @Test
    fun rebuildSucceedsOnSecondAttempt_afterOneExtraSleep() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            if (calls <= 4) throw IOException("重建仍读失败")
            "prefs"
        }

        assertEquals("第二次重建尝试应成功", "prefs", result)
        assertEquals("只删目标文件 1 次", 1, recorder.deleteCalls)
        assertEquals("绝不重置共享 MasterKey", 0, recorder.resetKeyCalls)
        // 阶段 1 两次等待 + 阶段 2 一次 120ms 间隔
        assertEquals("应包含阶段 2 的 120ms 间隔", listOf(120L, 250L, 120L), recorder.slept)
    }

    // ── 阶段 3：兜底重置 MasterKey ────────────────────────────────────

    @Test
    fun deadMasterKey_resetsOnceAndRebuilds() {
        val recorder = Recorder()
        var calls = 0
        val result = recorder.run {
            calls++
            // 阶段 1（3 次）+ 阶段 2（2 次）全失败，重置 MasterKey 后成功
            if (calls <= 5) throw GeneralSecurityException("MasterKey 失效")
            "prefs"
        }

        assertEquals("重置 MasterKey 后应成功", "prefs", result)
        assertEquals("MasterKey 只重置 1 次", 1, recorder.resetKeyCalls)
        assertEquals("应进入 MasterKey 重置分支", 1, recorder.masterKeyResetCalls)
        // 阶段 2 删 1 次 + 阶段 3 再删 1 次
        assertEquals("删文件次数应为 2（阶段 2 + 阶段 3）", 2, recorder.deleteCalls)
        assertEquals("共尝试 6 次", 6, calls)
    }

    @Test
    fun masterKeyResetFailureStillPropagates() {
        val recorder = Recorder()
        val fatal = GeneralSecurityException("重置后仍失败")
        try {
            recorder.run { throw fatal }
            fail("最终仍失败时应向上抛出")
        } catch (expected: GeneralSecurityException) {
            assertEquals("应抛出原始异常", "重置后仍失败", expected.message)
        }
        assertEquals("只重置 1 次 MasterKey", 1, recorder.resetKeyCalls)
    }

    // ── 非可恢复异常：直接透传，绝不误删 ──────────────────────────────

    @Test
    fun nonCryptoException_propagatesWithoutDeletingFile() {
        val recorder = Recorder()
        val fatal = IllegalStateException("参数写错了")
        try {
            recorder.run { throw fatal }
            fail("非加密/IO 异常应直接透传")
        } catch (expected: IllegalStateException) {
            assertEquals("应透传原始异常", "参数写错了", expected.message)
        }
        assertEquals("非可恢复异常不能删文件", 0, recorder.deleteCalls)
        assertEquals("非可恢复异常不能重置 MasterKey", 0, recorder.resetKeyCalls)
        assertTrue("非可恢复异常不该触发重试", recorder.retryFailures.isEmpty())
    }

    @Test
    fun isRecoverableCryptoError_matchesOnlyExpectedTypes() {
        assertTrue(
            "GeneralSecurityException 可恢复",
            isRecoverableCryptoError(GeneralSecurityException("x")),
        )
        assertTrue("IOException 可恢复", isRecoverableCryptoError(IOException("x")))
        assertTrue(
            "ProviderException 可恢复",
            isRecoverableCryptoError(ProviderException("x")),
        )
        assertTrue(
            "包装后的 cause 链也应识别",
            isRecoverableCryptoError(RuntimeException(IOException("x"))),
        )
        assertFalse(
            "IllegalStateException 不可恢复",
            isRecoverableCryptoError(IllegalStateException("x")),
        )
        assertFalse(
            "IllegalArgumentException 不可恢复",
            isRecoverableCryptoError(IllegalArgumentException("x")),
        )
    }
}
