package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

private data class ToolStatus(val name: String, val status: String, val version: String)
private suspend fun inspectTools(token: String, versions: Boolean): List<ToolStatus> = withContext(Dispatchers.IO) {
    val path = if (versions) "/tools/check" else "/tools"
    val c = URL("http://127.0.0.1:18765" + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        c.instanceFollowRedirects = false
        c.connectTimeout = 5000
        c.readTimeout = 45000
        c.useCaches = false
        c.setRequestProperty("Authorization", "Bearer " + token)
        if (versions) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setFixedLengthStreamingMode(2)
            c.outputStream.use { it.write("{}".toByteArray()) }
        }
        check(c.responseCode == 200) { "Provider HTTP " + c.responseCode }
        val body = c.inputStream.bufferedReader().use { it.readText() }
        val a = JSONObject(body).getJSONArray("tools")
        check(a.length() <= 9) { "Unexpected inventory" }
        List(a.length()) { i ->
            val item = a.getJSONObject(i)
            ToolStatus(item.getString("name"), item.getString("status"), item.optString("version", ""))
        }
    } finally { c.disconnect() }
}

@Composable
internal fun ToolProviderPanel(state: NexusChatState, arabic: Boolean) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<ToolStatus>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    fun checkTools(versions: Boolean) {
        if (!state.connected || state.busy || busy) return
        busy = true
        error = ""
        val token = state.token
        scope.launch {
            try { rows = inspectTools(token, versions) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Provider unavailable" }
            finally { busy = false }
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Nexus Tool Provider", style = MaterialTheme.typography.headlineSmall)
            Text(tr("الأدوات المثبتة في Termux. فحص فقط، دون تثبيت أو تنفيذ أوامر عامة.", "Existing Termux tools. Diagnostics only; no installs or arbitrary commands."), style = MaterialTheme.typography.bodySmall)
            Text(if (state.connected) tr("الربط متصل", "Bridge paired") else tr("اربط Nexus AI أولاً، ثم عد إلى الأدوات.", "Pair Nexus AI first, then return to Tools."))
            Button(onClick = { checkTools(false) }, enabled = state.connected && !state.busy && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(tr("فحص توفر الأدوات", "Check availability"))
            }
            OutlinedButton(onClick = { checkTools(true) }, enabled = state.connected && !state.busy && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(tr("فحص الإصدارات محلياً", "Check local versions"))
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
            rows.forEach { row ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(row.name, style = MaterialTheme.typography.titleMedium)
                    Column {
                        Text(row.status, color = if (row.status == "AVAILABLE" || row.status == "VERIFIED") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (row.version.isNotBlank()) Text(row.version, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (rows.any { it.name == "pkg" }) Text(tr("pkg: توفر فقط؛ لا يتم تشغيل مدير الحزم.", "pkg: availability only; package manager is not invoked."), style = MaterialTheme.typography.bodySmall)
        }
    }
}
