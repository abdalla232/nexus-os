package com.nexus.os

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

internal class NexusChatState {
    var token by mutableStateOf("")
    var prompt by mutableStateOf("")
    var reply by mutableStateOf("")
    var sent by mutableStateOf("")
    var error by mutableStateOf("")
    var connected by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var firstMs by mutableStateOf<Long?>(null)
    var totalMs by mutableStateOf<Long?>(null)
}

private object LabBridge {
    private const val BASE = "http://127.0.0.1:18765"
    private fun connection(path: String, token: String): HttpURLConnection =
        (URL(BASE + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 210000
            useCaches = false
            setRequestProperty("Authorization", "Bearer " + token)
        }

    suspend fun health(token: String): Boolean = withContext(Dispatchers.IO) {
        val c = connection("/health", token)
        try {
            c.readTimeout = 5000
            c.responseCode == 200 && c.inputStream.bufferedReader().use {
                JSONObject(it.readLine()).optString("service") == "nexus-lab-v1"
            }
        } finally { c.disconnect() }
    }

    suspend fun chat(token: String, prompt: String, delta: suspend (String) -> Unit) =
        withContext(Dispatchers.IO) {
            val c = connection("/chat", token)
            try {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = JSONObject().put("prompt", prompt).toString().toByteArray(Charsets.UTF_8)
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
                if (c.responseCode != 200) error("Bridge HTTP " + c.responseCode)
                var completed = false
                val pending = StringBuilder()
                var lastUpdate = 0L
                suspend fun flush() {
                    if (pending.isNotEmpty()) {
                        delta(pending.toString())
                        pending.setLength(0)
                        lastUpdate = SystemClock.elapsedRealtime()
                    }
                }
                c.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        val event = JSONObject(line)
                        when (event.optString("type")) {
                            "delta" -> {
                                pending.append(event.getString("text"))
                                if (SystemClock.elapsedRealtime() - lastUpdate >= 50 || pending.length >= 512) flush()
                            }
                            "done" -> { flush(); completed = true; break }
                            "error" -> { flush(); error(event.optString("message", "Bridge error")) }
                        }
                    }
                }
                check(completed) { "Connection ended before completion" }
            } finally { c.disconnect() }
        }
}

@Composable
internal fun NexusChat(state: NexusChatState, arabic: Boolean, scope: CoroutineScope, modifier: Modifier = Modifier) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    val list = rememberLazyListState()
    LaunchedEffect(state.sent) {
        if (state.sent.isNotEmpty()) list.scrollToItem(0)
    }
    Column(modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nexus AI · LAB", style = MaterialTheme.typography.titleLarge)
        Text(tr("اتصال تجريبي محلي. كل رسالة تبدأ جلسة جديدة. لا تستخدم بيانات حساسة أو مشاريع حقيقية.",
            "Local lab connection. Each prompt starts a new session. Do not use sensitive data or real projects."),
            style = MaterialTheme.typography.bodySmall)
        if (!state.connected) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.token,
                onValueChange = { state.token = it.trim().take(128); state.connected = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                label = { Text(tr("رمز الربط", "Bridge token")) }
            )
            Button(enabled = !state.busy && state.token.length >= 32, onClick = {
                state.busy = true
                state.error = ""
                scope.launch {
                    try {
                        state.connected = LabBridge.health(state.token)
                        if (!state.connected) state.error = tr("فشل الاتصال أو المصادقة", "Connection or authentication failed")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        state.connected = false
                        state.error = e.javaClass.simpleName
                    } finally { state.busy = false }
                }
            }) { Text(tr("ربط", "Connect")) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (state.connected) tr("متصل محلياً — تجريبي", "Local lab connected") else tr("غير متصل", "Disconnected"), Modifier.weight(1f))
            if (state.connected) TextButton(enabled = !state.busy, onClick = { state.connected = false; state.token = "" }) { Text(tr("فصل", "Disconnect")) }
        }
        state.firstMs?.let { first ->
            Text(tr("أول رد", "First text") + ": " + first + " ms" + (state.totalMs?.let { "  ·  " + tr("الإجمالي", "Total") + ": " + it + " ms" } ?: ""), style = MaterialTheme.typography.labelSmall)
        }
        if (state.error.isNotBlank()) Text(state.error, color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.sent.isNotBlank()) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(tr("أنت", "You"), style = MaterialTheme.typography.labelLarge)
                        Text(state.sent)
                    }
                }
            }
            if (state.reply.isNotBlank() || state.busy && state.sent.isNotBlank()) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Codex", style = MaterialTheme.typography.labelLarge)
                        Text(state.reply.ifBlank { tr("جاري المعالجة…", "Working…") })
                    }
                }
            }
        }
        OutlinedTextField(state.prompt, { state.prompt = it.take(4000) },
            label = { Text(tr("رسالة جديدة", "New message")) },
            modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4, enabled = !state.busy)
        Button(modifier = Modifier.fillMaxWidth(),
            enabled = state.connected && !state.busy && state.prompt.isNotBlank(),
            onClick = {
                val prompt = state.prompt.trim()
                val token = state.token
                state.firstMs = null
                state.totalMs = null
                val started = SystemClock.elapsedRealtime()
                state.sent = prompt
                state.prompt = ""
                state.reply = ""
                state.error = ""
                state.busy = true
                scope.launch {
                    try {
                        LabBridge.chat(token, prompt) { part ->
                            withContext(Dispatchers.Main) {
                                if (state.firstMs == null) state.firstMs = SystemClock.elapsedRealtime() - started
                                state.reply += part
                            }
                        }
                        state.totalMs = SystemClock.elapsedRealtime() - started
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { state.error = e.message ?: "Bridge error"; state.connected = false }
                    finally { state.busy = false }
                }
            }) { Text(if(state.busy) tr("جاري العمل", "Working") else tr("إرسال", "Send")) }
    }
}
