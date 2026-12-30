package com.huelpocket.app.ui.components

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer

/**
 * 纯离线轻量二维码帧解码器（仅实例化 [QRCodeReader]，供 R8 完整裁剪 ZXing 全部一维码/其他码制）。
 *
 * 相比捆绑 ML Kit（~3.4 MB native .so + 3 个 TFLite 模型 + GMS 埋点类），
 * 该解码器纯 JVM 字节码仅约 50–70 KB、零 `.so`、零 GMS 依赖，100% 国内离线可用。
 *
 * 非线程安全：仅应在单线程 [ImageAnalysis] executor 内调用。
 */
internal class QrFrameDecoder {

    private val reader = QRCodeReader()
    private val hints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
        DecodeHintType.ALSO_INVERTED to true,
    )

    private var yBuffer = ByteArray(0)
    private var frameCounter = 0

    /**
     * 直接读取 YUV_420_888 帧的 Y（亮度）平面并解码 QR 码。
     *
     * QR 码具备 3 个定位角，天然支持 0°/90°/180°/270° 全方向识别，无需耗 CPU 旋转缓冲区。
     */
    fun decodeYPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
    ): String? {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0) return null
        val yData = copyYPlane(buffer, width, height, rowStride, pixelStride) ?: return null
        return decodeLuminance(yData, width, height)
    }

    /** 供单测与灰度数组直接调用的多策略 QR 解码。 */
    internal fun decodeLuminance(yData: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || yData.size < width * height) return null
        val frameIdx = frameCounter++

        // Pass 1：中心 72% 裁切区 + HybridBinarizer（过滤闸机边框/洗衣机文字干扰，耗时最短）
        val cropW = (width * 0.72f).toInt().coerceIn(1, width)
        val cropH = (height * 0.72f).toInt().coerceIn(1, height)
        val cropLeft = (width - cropW) / 2
        val cropTop = (height - cropH) / 2

        val centerSource = PlanarYUVLuminanceSource(
            yData,
            width,
            height,
            cropLeft,
            cropTop,
            cropW,
            cropH,
            false,
        )
        tryDecode(centerSource, useGlobal = false)?.let { return it }

        // Pass 2：整帧兜底（偶数帧用 GlobalHistogramBinarizer 应对反光/模糊/弱光，奇数帧用 HybridBinarizer）
        val fullSource = PlanarYUVLuminanceSource(
            yData,
            width,
            height,
            0,
            0,
            width,
            height,
            false,
        )
        val preferGlobal = (frameIdx % 2 == 0)
        tryDecode(fullSource, useGlobal = preferGlobal)?.let { return it }

        // Pass 3：整帧显式反色兜底（QRCodeReader 不自动处理 ALSO_INVERTED；
        // InvertedLuminanceSource 为零拷贝视图，兼容深色模式屏幕及近距离大尺寸反白二维码）
        tryDecode(fullSource.invert(), useGlobal = false)?.let { return it }
        return null
    }

    private fun tryDecode(source: LuminanceSource, useGlobal: Boolean): String? {
        val binarizer = if (useGlobal) GlobalHistogramBinarizer(source) else HybridBinarizer(source)
        val bitmap = BinaryBitmap(binarizer)
        return try {
            reader.decode(bitmap, hints).text?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: ReaderException) {
            null
        } catch (_: ArrayIndexOutOfBoundsException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun copyYPlane(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
    ): ByteArray? {
        val required = width * height
        if (yBuffer.size < required) {
            yBuffer = ByteArray(required)
        }
        val dup = buffer.duplicate()
        val limit = dup.limit()

        if (pixelStride == 1 && rowStride == width) {
            if (limit < required) return null
            dup.position(0)
            dup.get(yBuffer, 0, required)
            return yBuffer
        }

        if (pixelStride == 1) {
            for (row in 0 until height) {
                val srcPos = row * rowStride
                if (srcPos + width > limit) return null
                dup.position(srcPos)
                dup.get(yBuffer, row * width, width)
            }
            return yBuffer
        }

        var dst = 0
        for (row in 0 until height) {
            val rowStart = row * rowStride
            for (col in 0 until width) {
                val idx = rowStart + col * pixelStride
                if (idx >= limit) return null
                yBuffer[dst++] = dup.get(idx)
            }
        }
        return yBuffer
    }
}
