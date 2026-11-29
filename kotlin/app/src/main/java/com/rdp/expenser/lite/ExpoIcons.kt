package com.rdp.expenser.lite

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

private val ionicons = FontFamily(Font(R.font.ionicons))
private val glyphs = mapOf(
    "home" to 0xf382,
    "home-outline" to 0xf383,
    "card" to 0xf1e7,
    "card-outline" to 0xf1e8,
    "cash" to 0xf205,
    "swap-horizontal" to 0xf5b0,
    "flash" to 0xf316,
    "flash-outline" to 0xf31a,
    "pie-chart" to 0xf4b7,
    "pie-chart-outline" to 0xf4b8,
    "person" to 0xf4a5,
    "person-outline" to 0xf4ac,
    "eye" to 0xf2e6,
    "eye-off" to 0xf2e7,
    "eye-outline" to 0xf2ea,
    "eye-off-outline" to 0xf2e8,
    "add" to 0xf103,
    "trending-up" to 0xf5fb,
    "trending-down" to 0xf5f8,
    "chevron-forward" to 0xf23b,
    "chevron-down" to 0xf232,
    "chevron-back" to 0xf229,
    "arrow-back" to 0xf127,
    "arrow-down" to 0xf12d,
    "arrow-up" to 0xf145,
    "wallet-outline" to 0xf626,
    "refresh-outline" to 0xf518,
    "receipt-outline" to 0xf50f,
    "pricetag-outline" to 0xf4eb,
    "cloud-offline-outline" to 0xf25b,
    "close" to 0xf24a,
    "checkmark" to 0xf21d,
    "checkmark-circle-outline" to 0xf21f,
    "checkmark-circle" to 0xf21e,
    "trash-outline" to 0xf5f6,
    "create-outline" to 0xf293,
    "settings-outline" to 0xf56c,
    "log-out-outline" to 0xf3d1,
    "grid-outline" to 0xf356,
    "remove-circle-outline" to 0xf522,
    "git-branch-outline" to 0xf33b,
    "chatbubble-ellipses-outline" to 0xf213,
    "moon" to 0xf460,
    "sunny" to 0xf5ad,
    "phone-portrait-outline" to 0xf4b5,
    "mail-outline" to 0xf434,
    "ellipse-outline" to 0xf2cc,
    "calendar-outline" to 0xf1d6,
    "time-outline" to 0xf5de,
    "download-outline" to 0xf2ba,
    "shield-outline" to 0xf57e,
    "cloud-download-outline" to 0xf258,
    "alert-circle-outline" to 0xf114,
    "repeat-outline" to 0xf530,
    "pause-outline" to 0xf497,
    "play-outline" to 0xf4d6,
    "restaurant-outline" to 0xf536,
    "car-outline" to 0xf1e2,
    "bag-handle-outline" to 0xf15f,
    "ellipsis-horizontal-circle-outline" to 0xf2d0,
    "briefcase-outline" to 0xf1b2,
    "gift-outline" to 0xf338,
    "swap-horizontal-outline" to 0xf5b1,
    "school-outline" to 0xf55d,
    "people-outline" to 0xf4a3,
    "barbell-outline" to 0xf173,
    "airplane-outline" to 0xf10a,
)

@Composable
internal fun ExpoIcon(name: String, size: Int, color: Color = MaterialTheme.colorScheme.onSurface,
    description: String? = null) {
    val glyph = glyphs.getValue(name)
    Text(String(Character.toChars(glyph)),
        modifier = if (description == null) Modifier.clearAndSetSemantics { } else Modifier.semantics { contentDescription = description },
        color = color, style = TextStyle(fontFamily = ionicons, fontSize = size.sp, lineHeight = size.sp))
}
