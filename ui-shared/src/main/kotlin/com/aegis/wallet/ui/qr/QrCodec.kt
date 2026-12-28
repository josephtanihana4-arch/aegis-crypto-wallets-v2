package com.aegis.wallet.ui.qr

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.wallet.core.airgap.AirGapProtocol
import com.aegis.wallet.ui.theme.AegisColors
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.delay

object QrCodec {
    fun generateQrBitmap(content: String, sizePx: Int = 720): Bitmap {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }
}

@Composable
fun StaticQrImage(
    content: String,
    modifier: Modifier = Modifier
) {
    val bitmap = remember(content) { QrCodec.generateQrBitmap(content) }
    Box(
        modifier = modifier
            .sizeIn(maxWidth = 264.dp, maxHeight = 264.dp)
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(androidx.compose.ui.graphics.Color.White)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "QR Code",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .sizeIn(maxWidth = 240.dp, maxHeight = 240.dp)
                .aspectRatio(1f)
        )
    }
}

/**
 * Displays single-frame or automatically animated multi-frame QR codes for large PSBTs / transactions.
 */
@Composable
fun AnimatedAirGapQrDisplay(
    payload: String,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    val frames = remember(payload) { AirGapProtocol.toQrFrames(payload) }
    val bitmaps = remember(frames) { frames.map { QrCodec.generateQrBitmap(it) } }
    var currentIndex by remember(payload) { mutableIntStateOf(0) }
    var playing by remember(payload) { mutableStateOf(true) }

    LaunchedEffect(frames, playing) {
        if (frames.size > 1 && playing) {
            while (true) {
                delay(650L)
                currentIndex = (currentIndex + 1) % frames.size
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(AegisColors.CardDark)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = AegisColors.TextPrimary,
            textAlign = TextAlign.Center
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = AegisColors.TextSecondary,
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .sizeIn(maxWidth = 264.dp, maxHeight = 264.dp)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(androidx.compose.ui.graphics.Color.White)
                .padding(10.dp),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = bitmaps[currentIndex.coerceIn(bitmaps.indices)].asImageBitmap(),
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .sizeIn(maxWidth = 244.dp, maxHeight = 244.dp)
                    .aspectRatio(1f)
            )
        }
        if (frames.size > 1) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Animated QR Frame ${currentIndex + 1} / ${frames.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        playing = false
                        currentIndex = if (currentIndex == 0) frames.lastIndex else currentIndex - 1
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.TextPrimary)
                ) { Text("Prev") }
                OutlinedButton(
                    onClick = { playing = !playing },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                ) { Text(if (playing) "Pause" else "Play") }
                OutlinedButton(
                    onClick = {
                        playing = false
                        currentIndex = (currentIndex + 1) % frames.size
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AegisColors.TextPrimary)
                ) { Text("Next") }
            }
        }
    }
}
