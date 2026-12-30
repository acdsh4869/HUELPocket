package com.huelpocket.app.ui.components

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class QrFrameDecoderTest {

    private fun renderQrGrayscale(
        content: String,
        size: Int = 240,
        inverted: Boolean = false,
    ): ByteArray {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val out = ByteArray(size * size)
        val fg = if (inverted) 245.toByte() else 15.toByte()
        val bg = if (inverted) 15.toByte() else 245.toByte()
        for (y in 0 until size) {
            val rowOff = y * size
            for (x in 0 until size) {
                out[rowOff + x] = if (matrix.get(x, y)) fg else bg
            }
        }
        return out
    }

    private fun rotate90(src: ByteArray, size: Int): ByteArray {
        val dst = ByteArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                dst[x * size + (size - 1 - y)] = src[y * size + x]
            }
        }
        return dst
    }

    @Test
    fun decodesStandardLibraryQr() {
        val url = "https://zhstsg-jx.5read.com/seat/checkin?id=A102&floor=3"
        val decoder = QrFrameDecoder()
        val frame = renderQrGrayscale(url)
        assertEquals("Should decode standard library QR", url, decoder.decodeLuminance(frame, 240, 240))
    }

    @Test
    fun decodesRotatedAndInvertedQr() {
        val payload = "https://m.qiekj.com/device?NQT=987654321"
        val decoder = QrFrameDecoder()
        val rotated = rotate90(renderQrGrayscale(payload), 240)
        assertEquals("Should decode 90-degree rotated QR", payload, decoder.decodeLuminance(rotated, 240, 240))

        val inverted = renderQrGrayscale(payload, inverted = true)
        assertEquals("Should decode inverted dark-mode QR", payload, decoder.decodeLuminance(inverted, 240, 240))
    }

    @Test
    fun decodesPaddedRowStrideYPlane() {
        val payload = "HUEL-WASHER-202601"
        val size = 240
        val rowStride = 256
        val tight = renderQrGrayscale(payload, size)
        val padded = ByteArray(rowStride * size)
        for (row in 0 until size) {
            System.arraycopy(tight, row * size, padded, row * rowStride, size)
        }
        val decoder = QrFrameDecoder()
        val decoded = decoder.decodeYPlane(
            buffer = ByteBuffer.wrap(padded),
            width = size,
            height = size,
            rowStride = rowStride,
            pixelStride = 1,
        )
        assertEquals("Should handle padded CameraX Y-plane rowStride", payload, decoded)
    }

    @Test
    fun returnsNullOnBlankOrInvalidInput() {
        val decoder = QrFrameDecoder()
        assertNull("Should return null on invalid dimensions", decoder.decodeLuminance(ByteArray(10), 0, 10))
        assertNull("Should return null on blank gray frame", decoder.decodeLuminance(ByteArray(240 * 240) { 128.toByte() }, 240, 240))
    }
}
