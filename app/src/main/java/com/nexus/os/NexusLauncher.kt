package com.nexus.os

import android.content.SharedPreferences
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun loadShortcutOrder(prefs: SharedPreferences): List<String> {
    val pins = prefs.getStringSet("experience_pins", setOf("ai", "files", "trading", "terminal", "apps")).orEmpty()
    val priorOrder = prefs.getString("experience_pin_order", "").orEmpty().split(',')
    return (priorOrder + tiles.map { it.id }).distinct().filter { it in pins && tiles.any { tile -> tile.id == it } }
}

@Composable
internal fun NexusHome(
    arabic: Boolean, connected: Boolean, busy: Boolean, showClock: Boolean, showWidgets: Boolean,
    now: Long, battery: Int?, tasksDone: Int, tasksTotal: Int, pinned: List<String>, open: (String) -> Unit,
) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    val colors = MaterialTheme.colorScheme
    NexusGlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(colors.primaryContainer, colors.surface.copy(alpha = .85f)))
            ).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            NexusConnection(connected, arabic)
            Text(tr("السوق والأبحاث", "Market & research"), style = MaterialTheme.typography.headlineMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { open("auto") }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
                    Text("AutoTrade", textAlign = TextAlign.Center)
                }
                OutlinedButton(onClick = { open("gmgn") }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
                    Text("GMGN")
                }
            }
        }
    }

    if (showClock) {
        val locale = if (arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH
        val time = remember(now, locale) { SimpleDateFormat("HH:mm", locale).format(Date(now)) }
        val date = remember(now, locale) { SimpleDateFormat(if (arabic) "EEE، d MMM" else "EEE, d MMM", locale).format(Date(now)) }
        NexusGlassCard(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Schedule, null, tint = colors.primary)
                Text(time, style = MaterialTheme.typography.titleLarge)
                Text(date, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Icon(Icons.Outlined.BatteryStd, tr("البطارية", "Battery"), tint = colors.onSurfaceVariant)
                Text(battery?.let { "$it%" } ?: "—", style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    if (showWidgets) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeWidget("ai", "Codex", when {
                busy -> tr("يعمل الآن", "Working")
                connected -> tr("متصل", "Connected")
                else -> tr("غير متصل", "Offline")
            }, Modifier.weight(1f).fillMaxHeight(), open)
            HomeWidget("tasks", tr("المهام", "Tasks"), tr("${tasksTotal - tasksDone} متبقية", "${tasksTotal - tasksDone} open"),
                Modifier.weight(1f).fillMaxHeight(), open)
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeWidget("shrine", "Shrine Live", tr("رصد الصفقات", "Trade observation"), Modifier.weight(1f).fillMaxHeight(), open)
            HomeWidget("paper", tr("المحفظة الورقية", "Paper wallet"), tr("الصفقات اليدوية", "Manual positions"),
                Modifier.weight(1f).fillMaxHeight(), open)
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("الاختصارات", "Shortcuts"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { open("apps") }) { Text(tr("كل التطبيقات", "All apps")) }
    }
    if (pinned.isEmpty()) {
        Text(tr("ثبّت اختصارات من شاشة التطبيقات.", "Pin shortcuts from Apps."),
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    } else {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            pinned.mapNotNull { id -> tiles.find { it.id == id } }.forEach { tile ->
                LauncherTile(tile, arabic, Modifier.width(78.dp), open = open)
            }
        }
    }
}

@Composable
private fun HomeWidget(id: String, title: String, detail: String, modifier: Modifier, open: (String) -> Unit) {
    NexusGlassCard(modifier.clickable(role = Role.Button) { open(id) }) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ModuleIcon(id, tiles.first { it.id == id }.icon, Modifier.size(34.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun NexusApps(arabic: Boolean, pinned: List<String>, changePins: (List<String>) -> Unit, open: (String) -> Unit) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val apps = tiles.filter { it.id != "apps" }
    val matches = apps.filter { it.ar.contains(query, true) || it.en.contains(query, true) || it.id.contains(query, true) }
    OutlinedTextField(
        query, { query = it.take(80) }, singleLine = true,
        label = { Text(tr("ابحث في التطبيقات", "Search apps")) }, modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large, leadingIcon = { Icon(Icons.Outlined.Search, null) },
        trailingIcon = if (query.isBlank()) null else {
            { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Clear, tr("مسح البحث", "Clear search")) } }
        },
    )
    if (query.isBlank()) {
        NexusGlassCard(Modifier.fillMaxWidth().animateContentSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("الاختصارات المثبتة", "Pinned shortcuts"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { editing = true }) { Text(tr("تعديل", "Edit")) }
            }
            if (pinned.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    pinned.mapNotNull { id -> tiles.find { it.id == id } }.forEach { tile ->
                        LauncherTile(tile, arabic, Modifier.width(73.dp), open = open)
                    }
                }
            }
        }
    }
    NexusSection(tr("التطبيقات", "Applications"))
    if (matches.isEmpty()) NexusStatus(tr("لا توجد تطبيقات مطابقة", "No matching apps"))
    matches.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { tile ->
                LauncherTile(tile, arabic, Modifier.weight(1f), tile.id in pinned, open) { pending = tile.id }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }

    pending?.let { id ->
        val tile = tiles.first { it.id == id }
        val isPinned = id in pinned
        AlertDialog(onDismissRequest = { pending = null }, title = { Text(tr(tile.ar, tile.en)) },
            confirmButton = {
                TextButton(onClick = {
                    changePins(if (isPinned) pinned - id else pinned + id)
                    pending = null
                }) { Text(if (isPinned) tr("إلغاء التثبيت", "Unpin") else tr("تثبيت الاختصار", "Pin shortcut")) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(tr("إلغاء", "Cancel")) } })
    }
    if (editing) {
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(tr("ترتيب الاختصارات", "Arrange shortcuts")) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    (pinned + tiles.map { it.id }).distinct().forEach { id ->
                        val tile = tiles.first { it.id == id }
                        val index = pinned.indexOf(id)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = index >= 0, onCheckedChange = { checked ->
                                changePins(if (checked) pinned + id else pinned - id)
                            })
                            Text(tr(tile.ar, tile.en), Modifier.weight(1f))
                            if (index >= 0) {
                                fun move(to: Int) = changePins(pinned.toMutableList().apply { add(to, removeAt(index)) })
                                IconButton(onClick = { move(index - 1) }, enabled = index > 0) {
                                    Icon(Icons.Outlined.KeyboardArrowUp, tr("تقديم ${tile.ar}", "Move ${tile.en} up"))
                                }
                                IconButton(onClick = { move(index + 1) }, enabled = index < pinned.lastIndex) {
                                    Icon(Icons.Outlined.KeyboardArrowDown, tr("تأخير ${tile.ar}", "Move ${tile.en} down"))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editing = false }) { Text(tr("تم", "Done")) } })
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LauncherTile(tile: Tile, arabic: Boolean, modifier: Modifier, pinned: Boolean = false,
    open: (String) -> Unit, edit: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val label = if (arabic) tile.ar else tile.en
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier.clip(shape).then(if (edit == null) Modifier.clickable(role = Role.Button) { open(tile.id) }
            else Modifier.combinedClickable(
                role = Role.Button, onClick = { open(tile.id) }, onLongClick = edit,
                onLongClickLabel = if (arabic) "خيارات اختصار $label" else "$label shortcut options",
            )).padding(vertical = 5.dp).heightIn(min = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            ModuleIcon(tile.id, tile.icon, Modifier.size(47.dp))
            if (pinned) Icon(Icons.Outlined.PushPin, if (arabic) "مثبّت" else "Pinned",
                Modifier.align(Alignment.TopEnd).size(16.dp).clip(MaterialTheme.shapes.extraSmall)
                    .background(lerp(colors.surface, colors.primary, .17f))
                    .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.extraSmall).padding(2.dp),
                tint = colors.onSurface)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
