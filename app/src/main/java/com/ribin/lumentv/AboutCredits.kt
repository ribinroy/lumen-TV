package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.BasicText
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Who built LumenTV (Settings → About). TVs rarely have a browser, so each link has a QR code. */
internal val CREDIT_LINKS = listOf(
    "ribinroy.com" to "https://ribinroy.com",
    "github.com/ribinroy" to "https://github.com/ribinroy",
)

private val Muted = Color(0xFF8A93A6)
private val Accent = Color(0xFF8FB9FF)
private val CardBg = Color(0x0FFFFFFF)
private val CardFocusedBg = Color(0x1FFFFFFF)
private val BorderC = Color(0x1AFFFFFF)

/** "Built by Ribin Roy" with the logo mark. */
@Composable
internal fun CreditRow() {
    CreditCard(onClick = {}) {
        Image(painterResource(R.drawable.lumen_logo), contentDescription = null, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Label("Built by Ribin Roy", 17.sp, FontWeight.SemiBold, Color.White)
            Spacer(Modifier.height(3.dp))
            Label("Design and code. Scan a code below with your phone.", 13.sp, FontWeight.Normal, Muted)
        }
    }
}

/** A link as clean text + a small locally generated QR code; OK opens a browser if one exists. */
@Composable
internal fun CreditLinkRow(label: String, url: String) {
    val context = LocalContext.current
    val canOpen = remember(url) { browserIntent(context, url) != null }
    CreditCard(onClick = { browserIntent(context, url)?.let { runCatching { context.startActivity(it) } } }) {
        Column(Modifier.weight(1f)) {
            Label(label, 17.sp, FontWeight.SemiBold, Color.White)
            Spacer(Modifier.height(3.dp))
            Label(if (canOpen) "Scan the code, or press OK to open" else "Scan the code with your phone", 13.sp, FontWeight.Normal, Muted)
        }
        Spacer(Modifier.width(16.dp))
        QrCode(url, 84.dp)
    }
}

private fun browserIntent(context: Context, url: String): Intent? {
    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return i.takeIf { runCatching { it.resolveActivity(context.packageManager) }.getOrNull() != null }
}

/** QR code drawn locally (zxing encoder, no network): dark modules on a white tile. */
@Composable
internal fun QrCode(text: String, size: Dp, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text) }
    Box(
        modifier
            .size(size)
            .background(Color.White, RoundedCornerShape(8.dp))
            .padding(6.dp) // quiet zone
            .drawWithCache {
                val path = Path()
                if (matrix != null) {
                    val cell = this.size.minDimension / matrix.width
                    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                        if (matrix[x, y]) path.addRect(Rect(Offset(x * cell, y * cell), Size(cell + 0.35f, cell + 0.35f)))
                    }
                }
                onDrawBehind { drawPath(path, Color(0xFF0B0F18)) }
            },
    )
}

private fun encodeQr(text: String): BitMatrix? = runCatching {
    QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
}.getOrNull()

/** Same glass card look as the other Settings rows. */
@Composable
private fun CreditCard(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .onKeyEvent { e ->
                if (e.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    (e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER)
                ) { onClick(); true } else false
            }
            .background(if (focused) CardFocusedBg else CardBg, shape)
            .border(if (focused) 2.dp else 1.dp, if (focused) Accent else BorderC, shape)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun Label(text: String, size: TextUnit, weight: FontWeight, color: Color) {
    BasicText(text, style = TextStyle(fontFamily = Manrope, fontSize = size, fontWeight = weight, color = color), maxLines = 1)
}
