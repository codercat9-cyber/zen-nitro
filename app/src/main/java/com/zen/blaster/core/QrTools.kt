package com.zen.blaster.core

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

// ============================================================================
//  Оффлайн QR-генерация и декодирование из картинки (com.google.zxing:core).
//  Без Google Play Services и без разрешения CAMERA.
// ============================================================================
object QrTools {

    fun encodeMatrix(text: String, sizePx: Int = 512): BitMatrix? {
        if (text.isBlank()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 2,
            )
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        } catch (_: Throwable) {
            null
        }
    }

    fun encodeBitmap(text: String, sizePx: Int = 512): Bitmap? {
        val m = encodeMatrix(text, sizePx) ?: return null
        val w = m.width
        val h = m.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val offset = y * w
            for (x in 0 until w) {
                pixels[offset + x] = if (m.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    fun decodePixels(width: Int, height: Int, pixels: IntArray): String? = try {
        val source = RGBLuminanceSource(width, height, pixels)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        MultiFormatReader().decode(bitmap).text
    } catch (_: Throwable) {
        null
    }

    fun decodeBitmap(bmp: Bitmap): String? {
        val scaled = if (bmp.width > 1280 || bmp.height > 1280) {
            val scale = 1280f / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else bmp
        return try {
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            decodePixels(scaled.width, scaled.height, pixels)
        } finally {
            if (scaled !== bmp) scaled.recycle()
        }
    }
}
