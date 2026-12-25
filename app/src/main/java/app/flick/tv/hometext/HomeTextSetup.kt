package app.flick.tv.hometext

import app.flick.tv.homeassistant.HaPolicy
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

internal object HomeTextSetup {
    const val QR_SIZE = 320
    fun integrationUrl(address: String): String =
        HaPolicy.canonicalUrl(address) + "/config/integrations/integration/flick"

    /** Generated locally; the setup link contains no token or pairing secret. */
    fun qrPixels(url: String): IntArray {
        require(url.isNotBlank() && url.length <= 2200)
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, QR_SIZE, QR_SIZE, hints)
        return IntArray(QR_SIZE * QR_SIZE) { index ->
            if (matrix[index % QR_SIZE, index / QR_SIZE]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
}
