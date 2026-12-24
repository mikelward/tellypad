package tv.tellypad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import tv.tellypad.core.TellypadLog

/** Immutable square QR code module grid generated on-device. */
class QrCodeMatrix(
    val size: Int,
    private val modules: BooleanArray,
) {
    init {
        require(size > 0 && modules.size == size * size) {
            "Invalid QR matrix dimensions: size=$size modules=${modules.size}"
        }
    }

    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

object QrCodeEncoder {
    fun encode(content: String): QrCodeMatrix? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        return try {
            val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")
            val qr = Encoder.encode(trimmed, ErrorCorrectionLevel.M, hints)
            val matrix = qr.matrix ?: return null
            val size = matrix.width
            if (size <= 0 || size != matrix.height) return null
            val modules = BooleanArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    modules[y * size + x] = matrix.get(x, y).toInt() != 0
                }
            }
            QrCodeMatrix(size = size, modules = modules)
        } catch (e: Exception) {
            // Never log the encoded URL (it contains the one-time path token).
            TellypadLog.failure(e, "qr: failed to encode QR code")
            null
        }
    }
}

/** High-contrast, TV-scannable QR code on a white quiet-zone card. */
@Composable
fun QrCodeCard(
    matrix: QrCodeMatrix,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 180.dp,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(12.dp)
            .semantics { contentDescription = description },
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val cellSize = this.size.width / matrix.size
            val drawSize = Size(cellSize + 0.5f, cellSize + 0.5f)
            for (y in 0 until matrix.size) {
                for (x in 0 until matrix.size) {
                    if (matrix[x, y]) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(x * cellSize, y * cellSize),
                            size = drawSize,
                        )
                    }
                }
            }
        }
    }
}
