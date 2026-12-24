package app.mpvnova.player.library

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

internal object LibrarySyncQr {

    private const val PREFIX = "RZSYNC:1:"

    fun encode(code: String): String {
        require(LibrarySyncCodec.valid(code))
        return PREFIX + LibrarySyncCodec.normalize(code)
    }

    fun decode(value: String): String? {
        if (!value.startsWith(PREFIX)) return null
        val code = value.removePrefix(PREFIX)
        return code.takeIf {
            LibrarySyncCodec.valid(it)
        }
    }

    fun bitmap(code: String, size: Int = 640): Bitmap =
        bitmapRaw(encode(code), size)

    fun bitmapRaw(value: String, size: Int = 640): Bitmap {
        val matrix = QRCodeWriter().encode(
            value,
            BarcodeFormat.QR_CODE,
            size,
            size,
            mapOf(
                EncodeHintType.MARGIN to 4,
                EncodeHintType.ERROR_CORRECTION
                    to ErrorCorrectionLevel.M
            )
        )

        val pixels = IntArray(size * size)

        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] =
                    if (matrix[x, y]) Color.BLACK
                    else Color.WHITE
            }
        }

        return Bitmap.createBitmap(
            pixels,
            size,
            size,
            Bitmap.Config.ARGB_8888
        )
    }
}
