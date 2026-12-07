package com.nexus.os

import android.util.LruCache
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

private data class MarketIdentity(val source: String, val name: String, val symbol: String, val logo: String?)
private val identities = LruCache<String, MarketIdentity>(64)

internal fun rememberDexIdentity(pool: MemePool) {
    identities.put(pool.mint, MarketIdentity("DEX", pool.name, pool.symbol, pool.logo))
}

internal fun rememberGmgnIdentity(mint: String, token: JSONObject) {
    fun label(key: String) = token.optString(key).filter {
        !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt()
    }.trim().take(64).takeUnless { it.equals("null", true) }.orEmpty()
    val name = label("name")
    val symbol = label("symbol")
    val logo = safeTokenLogo(token.optString("logo"), "GMGN")
    if (validSolanaMint(mint) && (name.isNotBlank() || symbol.isNotBlank() || logo != null)) {
        identities.put(mint, MarketIdentity("GMGN", name, symbol, logo))
    }
}

internal fun marketMintLabel(mint: String) = if (mint.length > 18) mint.take(7) + "…" + mint.takeLast(5) else mint
internal fun nativeQuoteLabel(mint: String): String = when {
    mint == "So11111111111111111111111111111111111111112" -> "SOL"
    validSolanaMint(mint) -> marketMintLabel(mint)
    else -> "—"
}

internal fun JSONObject.marketDecimal(key: String): String? =
    (opt(key) as? Number)?.toString() ?: (opt(key) as? String)?.takeIf { it.toBigDecimalOrNull() != null }

@Composable
internal fun MarketIdentityRow(mint: String, arabic: Boolean) {
    val identity = remember(mint) { identities.get(mint) }
    val clipboard = LocalClipboardManager.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (identity != null) TokenLogo(identity.logo, identity.source, identity.symbol, 38.dp)
        Column(Modifier.weight(1f)) {
            val name = identity?.name?.ifBlank { identity.symbol }.orEmpty()
            if (name.isNotBlank()) Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (validSolanaMint(mint)) {
                Text(marketMintLabel(mint), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(if (arabic) "اختر عقد العملة" else "Select a token mint", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (validSolanaMint(mint)) IconButton(onClick = { clipboard.setText(AnnotatedString(mint)) }) {
            Icon(Icons.Outlined.ContentCopy, if (arabic) "نسخ عقد العملة" else "Copy token mint", Modifier.size(19.dp))
        }
    }
}

@Composable
internal fun MarketPrice(raw: String?, unit: String, source: String, arabic: Boolean) {
    val value = raw?.toDoubleOrNull()?.takeIf(Double::isFinite)
    var details by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(source, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(compactMarketPrice(value), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr))
                if (unit.isNotBlank()) Text(unit, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr))
            }
        }
        if (value != null) IconButton(onClick = { details = true }) {
            Icon(Icons.Outlined.Info, if (arabic) "السعر الدقيق" else "Exact price", Modifier.size(19.dp))
        }
    }
    if (details && value != null) {
        AlertDialog(onDismissRequest = { details = false }, title = { Text(if (arabic) "السعر الدقيق" else "Exact price") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(source)
                SelectionContainer { TechnicalText(raw.orEmpty().toBigDecimalOrNull()?.stripTrailingZeros()?.toString().orEmpty() + " " + unit) }
            } },
            confirmButton = { TextButton(onClick = { details = false }) { Text(if (arabic) "تم" else "Done") } })
    }
}

@Composable
internal fun CandleReadout(
    values: List<Pair<String, String?>>, volume: Pair<String, String?>, context: String, arabic: Boolean,
) {
    var details by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(context, Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            if (values.any { it.second != null }) TextButton(onClick = { details = true }) { Text(if (arabic) "القيم الدقيقة" else "Exact values") }
        }
        val fields = values + volume
        fields.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, raw) ->
                    Column(Modifier.weight(1f)) {
                        Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                        Text(compactMarketPrice(raw?.toDoubleOrNull()), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Ltr))
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (details) AlertDialog(
        onDismissRequest = { details = false }, title = { Text(if (arabic) "قيم الشمعة" else "Candle values") },
        text = { SelectionContainer { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            Text(context)
            (values + volume).forEach { (label, raw) ->
                Text(label, style = MaterialTheme.typography.labelMedium)
                TechnicalText(raw?.toBigDecimalOrNull()?.stripTrailingZeros()?.toString() ?: "—")
            }
        } } },
        confirmButton = { TextButton(onClick = { details = false }) { Text(if (arabic) "تم" else "Done") } },
    )
}

internal fun candleTime(ms: Long): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(ms))
