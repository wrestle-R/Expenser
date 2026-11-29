package com.rdp.expenser.lite

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class ExpoPalette(
    val text: Color, val muted: Color, val background: Color, val secondary: Color,
    val card: Color, val border: Color, val primary: Color, val foreground: Color,
    val tint: Color, val success: Color, val error: Color, val warning: Color,
    val bank: Color, val splitwise: Color, val accentAlpha: Float
) {
    val successBg get() = success.copy(alpha = accentAlpha)
    val errorBg get() = error.copy(alpha = accentAlpha)
    val warningBg get() = warning.copy(alpha = accentAlpha)
    fun payment(method: String) = when (method) {
        "bank" -> bank
        "cash" -> success
        "splitwise" -> splitwise
        else -> muted
    }
}

private val expoLight = ExpoPalette(Color(0xff434343), Color(0xff737373), Color(0xfff4f4f5),
    Color(0xffececec), Color(0xfffafafa), Color(0xffdadada), Color(0xff454545), Color.White,
    Color(0xff666666), Color(0xff22c55e), Color(0xffef4444), Color(0xfff59e0b),
    Color(0xff3b82f6), Color(0xfff97316), .10f)
private val expoDark = ExpoPalette(Color(0xffebebeb), Color(0xffadadad), Color(0xff202020),
    Color(0xff333333), Color(0xff2a2a2a), Color(0xff3c3c3c), Color(0xffd1d1d1), Color(0xff292929),
    Color(0xffd1d1d1), Color(0xff4ade80), Color(0xfff87171), Color(0xfffbbf24),
    Color(0xff60a5fa), Color(0xfffb923c), .15f)

internal val expoColors: ExpoPalette
    @Composable get() = if (MaterialTheme.colorScheme.background.luminance() < .5f) expoDark else expoLight

internal val paymentIcons = mapOf("bank" to "card", "cash" to "cash", "splitwise" to "swap-horizontal")

@Composable
internal fun onlineStatus(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    fun online() = manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    var connected by remember(manager) { mutableStateOf(online()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { connected = online() }
            override fun onLost(network: Network) { connected = online() }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { connected = online() }
        }
        manager.registerDefaultNetworkCallback(callback)
        connected = online()
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return connected
}

@Composable
internal fun ExpoText(text: String, size: Int = 14, color: Color = expoColors.text,
    weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE,
    align: TextAlign? = null, letterSpacing: TextUnit = TextUnit.Unspecified) {
    Text(text, modifier, color = color, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontSize = size.sp, fontWeight = weight, letterSpacing = letterSpacing,
            platformStyle = PlatformTextStyle(includeFontPadding = true)))
}

@Composable
internal fun ExpoCard(modifier: Modifier = Modifier, radius: Int = 16, padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = expoColors
    val shape = RoundedCornerShape(radius.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(colors.card).border(1.dp, colors.border, shape)
        .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
        .padding(padding), content = content)
}

@Composable
internal fun ExpoButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: String? = null, radius: Int = 10, size: Int = 14, vertical: Int = 10,
    horizontal: Int = 16, outlined: Boolean = false, enabled: Boolean = true,
    tint: Color = expoColors.primary, foreground: Color = expoColors.foreground) {
    val colors = expoColors
    val shape = RoundedCornerShape(radius.dp)
    val ink = if (outlined) colors.text else foreground
    Row(modifier.clip(shape).background(if (outlined) Color.Transparent else tint.copy(alpha = if (enabled) 1f else .65f))
        .then(if (outlined) Modifier.border(1.dp, colors.border, shape) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = horizontal.dp, vertical = vertical.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) ExpoIcon(icon, 18, ink)
        ExpoText(label, size, ink, FontWeight.SemiBold, align = TextAlign.Center)
    }
}

@Composable
internal fun ExpoIconButton(icon: String, label: String, onClick: () -> Unit, size: Int = 20,
    tint: Color = expoColors.text) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        ExpoIcon(icon, size, tint)
    }
}

@Composable
internal fun ExpoHeader(title: String, subtitle: String? = null, small: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            ExpoText(title, if (small) 20 else 24, weight = FontWeight.Bold)
            if (subtitle != null) ExpoText(subtitle, color = expoColors.muted, modifier = Modifier.padding(top = 2.dp))
        }
        actions()
    }
}

@Composable
internal fun StatusDot(color: Color, size: Int) = Box(Modifier.size(size.dp).background(color, CircleShape))

@Composable
internal fun ExpoInput(value: String, changed: (String) -> Unit, placeholder: String,
    modifier: Modifier = Modifier, label: String = placeholder, size: Int = 16, radius: Int = 12,
    padding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    background: Color = expoColors.secondary, options: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default, transformation: VisualTransformation = VisualTransformation.None,
    prefix: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val colors = expoColors
    val shape = RoundedCornerShape(radius.dp)
    BasicTextField(value, changed, modifier.fillMaxWidth().semantics { contentDescription = label },
        singleLine = true, textStyle = TextStyle(color = colors.text, fontSize = size.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = true)),
        cursorBrush = SolidColor(colors.primary), keyboardOptions = options, keyboardActions = actions,
        visualTransformation = transformation, decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().clip(shape).background(background).border(1.dp, colors.border, shape).padding(padding),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (prefix != null) ExpoText(prefix, size, colors.muted, FontWeight.SemiBold)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) ExpoText(placeholder, size, colors.muted)
                    inner()
                }
                if (trailing != null) trailing()
            }
        })
}
