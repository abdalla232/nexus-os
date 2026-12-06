package com.nexus.os

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Send
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.UUID

private fun uid() = UUID.randomUUID().toString()
internal data class ChatTurn(val user: String, val assistant: String)
internal data class ChatSession(val id: String = uid(), val turns: List<ChatTurn> = emptyList()) {
    val name get() = turns.firstOrNull()?.user?.take(32) ?: ""
}
internal data class ChatModel(val id: String, val efforts: List<String>, val default: String, val fast: Boolean, val preferred: Boolean)

internal class NexusChatState(context: Context) {
    private val prefs = context.getSharedPreferences("nexus_chat_v3", Context.MODE_PRIVATE)
    private val vault = PairingVault(context)
    var savedPairing by mutableStateOf(vault.hasSaved())
    var localOnly by mutableStateOf(true)
    var lastRoute by mutableStateOf("")
    var sessions by mutableStateOf(load())
    var selected by mutableStateOf(sessions.first().id)
    val current get() = sessions.first { it.id == selected }
    var token by mutableStateOf("")
    var prompt by mutableStateOf("")
    var reply by mutableStateOf("")
    var sent by mutableStateOf("")
    var error by mutableStateOf("")
    var connected by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var firstMs by mutableStateOf<Long?>(null)
    var totalMs by mutableStateOf<Long?>(null)
    var models by mutableStateOf<List<ChatModel>>(emptyList())
    var model by mutableStateOf("")
    var effort by mutableStateOf("")
    var fast by mutableStateOf(false)
    var stage by mutableStateOf("")
    var restored by mutableStateOf(false)
    var requestId by mutableStateOf("")
    var stopping by mutableStateOf(false)
    var proposal by mutableStateOf<AgentProposal?>(null)
    var agentJob by mutableStateOf<String?>(null)
    var agentBusy by mutableStateOf(false)
    private fun load(): List<ChatSession> = runCatching {
        val a = JSONArray(prefs.getString("sessions", "[]") ?: "[]")
        List(a.length()) { i ->
            val s = a.getJSONObject(i)
            val t = s.getJSONArray("turns")
            ChatSession(s.getString("id"), List(t.length()) { j ->
                val v = t.getJSONObject(j)
                ChatTurn(v.getString("user"), v.getString("assistant"))
            }.takeLast(12))
        }.take(8).ifEmpty { listOf(ChatSession()) }
    }.getOrDefault(listOf(ChatSession()))
    private fun save() {
        val a = JSONArray()
        sessions.forEach { s ->
            val t = JSONArray()
            s.turns.forEach { t.put(JSONObject().put("user", it.user).put("assistant", it.assistant)) }
            a.put(JSONObject().put("id", s.id).put("turns", t))
        }
        prefs.edit().putString("sessions", a.toString()).apply()
    }
    fun select(id: String) { proposal = null; agentJob = null; selected = id; sent = ""; reply = ""; prompt = ""; error = ""; stage = ""; firstMs = null; totalMs = null; restored = false }
    fun newChat() {
        val s = ChatSession()
        sessions = (listOf(s) + sessions).take(8)
        select(s.id); save()
    }
    fun deleteChat() {
        sessions = sessions.filterNot { it.id == selected }.ifEmpty { listOf(ChatSession()) }
        select(sessions.first().id); save()
    }
    fun complete(user: String, answer: String) {
        sessions = sessions.map { if (it.id == selected) it.copy(turns = (it.turns + ChatTurn(user, answer.take(8000))).takeLast(12)) else it }
        save()
    }
    fun reloadRecoveredChats() {
        check(!busy && !agentBusy)
        sessions=load()
        select(sessions.first().id)
        disconnect()
    }
    fun choose(m: ChatModel) { model = m.id; effort = m.default; fast = false }
    suspend fun pair(code:String, rememberCode:Boolean){
        val bearer=if(rememberCode) SavedBridgePairing.connect(code) else code
        LabBridge.health(bearer)
        if(rememberCode){
            withContext(Dispatchers.IO){vault.save(code)}
            savedPairing=true
        }
        token=bearer; connected=true; localOnly=true; models=emptyList();model="";effort="";fast=false
    }
    suspend fun reconnectSaved(){
        val key=withContext(Dispatchers.IO){vault.read()}?:return
        val bearer=SavedBridgePairing.connect(key)
        LabBridge.health(bearer)
        token=bearer; connected=true; localOnly=true; models=emptyList();model="";effort="";fast=false
    }
    suspend fun enableCodex(){
        check(connected)
        models=LabBridge.models(token)
        choose(models.firstOrNull{it.preferred}?:models.first())
        localOnly=false
    }
    suspend fun forgetPairing(){
        disconnect()
        withContext(Dispatchers.IO){vault.forget()}
        savedPairing=false
    }
    fun disconnect(){
        connected=false;token="";proposal=null;agentJob=null;localOnly=true
        models=emptyList();model="";effort="";fast=false
    }
}

private object LabBridge {
    private const val BASE = "http://127.0.0.1:18765"
    private fun connection(path: String, token: String): HttpURLConnection =
        (URL(BASE + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            instanceFollowRedirects = false; connectTimeout = 5000; readTimeout = 210000
            useCaches = false
            setRequestProperty("Authorization", "Bearer " + token)
        }
    private fun post(c: HttpURLConnection, body: JSONObject) {
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use { it.write(bytes) }
        check(c.responseCode == 200) { "Bridge HTTP " + c.responseCode }
    }
    suspend fun health(token:String)=withContext(Dispatchers.IO){
        val c=connection("/health",token)
        try{
            c.readTimeout=3000
            check(c.responseCode==200){"Bridge HTTP "+c.responseCode}
            val info=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
            check(info.optString("service")=="nexus-lab-v2"&&info.optBoolean("local_only_supported")){"Update Nexus bridge to Build 43"}
        }finally{c.disconnect()}
    }
    suspend fun models(token: String): List<ChatModel> = withContext(Dispatchers.IO) {
        val c = connection("/models", token)
        try {
            c.readTimeout = 45000
            check(c.responseCode == 200) { "Bridge HTTP " + c.responseCode }
            val a = JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getJSONArray("models")
            List(a.length()) { i ->
                val m = a.getJSONObject(i); val e = m.getJSONArray("efforts")
                ChatModel(m.getString("model"), List(e.length()) { e.getString(it) }, m.getString("default"), m.getBoolean("fast"), m.getBoolean("isDefault"))
            }.also { check(it.isNotEmpty()) }
        } finally { c.disconnect() }
    }
    suspend fun stop(token: String, id: String): Boolean = withContext(Dispatchers.IO) {
        val c = connection("/stop", token)
        try {
            c.readTimeout = 5000
            post(c, JSONObject().put("id", id))
            JSONObject(c.inputStream.bufferedReader().use { it.readText() }).getBoolean("accepted")
        } finally { c.disconnect() }
    }
    suspend fun chat(token: String, body: JSONObject, event: suspend (JSONObject) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val c = connection("/chat", token)
            try {
                post(c, body)
                val pending = StringBuilder()
                var last = 0L
                suspend fun flush() {
                    if (pending.isNotEmpty()) {
                        event(JSONObject().put("type", "delta").put("text", pending.toString()))
                        pending.setLength(0); last = SystemClock.elapsedRealtime()
                    }
                }
                c.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val e = JSONObject(reader.readLine() ?: error("Connection ended"))
                        when(e.optString("type")) {
                            "delta" -> {
                                pending.append(e.getString("text"))
                                if (SystemClock.elapsedRealtime()-last >= 80 || pending.length >= 512) flush()
                            }
                            "done" -> { flush(); return@withContext true }
                            "stopped" -> { flush(); return@withContext false }
                            "error" -> { flush(); error(e.optString("message")) }
                            "stage", "proposal" -> event(e)
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                false
            } finally { c.disconnect() }
        }
}

@Composable
internal fun NexusChat(state: NexusChatState, arabic: Boolean, scope: CoroutineScope, modifier: Modifier = Modifier) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    val list = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var settings by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var editSnapshot by remember(state.selected) { mutableStateOf(false) }
    var rememberCode by remember { mutableStateOf(false) }
    var pairingInput by remember { mutableStateOf("") }
    LaunchedEffect(state.prompt) { if(state.prompt.isBlank()) editSnapshot=false }
    LaunchedEffect(state.sent, state.selected, state.current.turns.size) {
        val count = state.current.turns.size + if (state.sent.isNotBlank()) 1 else 0
        if (count > 0) list.scrollToItem(count-1)
    }
    fun send() {
        val prompt = state.prompt.trim()
        if (prompt.isBlank() || state.busy || state.agentBusy || !state.connected) return
        val past = JSONArray()
        state.current.turns.forEach { past.put(JSONObject().put("user", it.user).put("assistant", it.assistant)) }
        val request = uid()
        val body = JSONObject().put("id", request).put("session", state.selected)
            .put("prompt", prompt).put("history", past).put("model", if(state.localOnly)"" else state.model)
            .put("effort", if(state.localOnly)"" else state.effort).put("tier", if (state.fast && !state.localOnly) "priority" else "default").put("local_only",state.localOnly)
        val token = state.token
        state.proposal = null
        state.agentJob = null
        state.requestId = request; state.sent = prompt; state.prompt = ""; state.reply = ""; state.error = ""
        state.lastRoute=""; state.stage = "connecting"; state.restored = false; state.busy = true; state.firstMs = null; state.totalMs = null
        val started = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                var candidate: AgentProposal? = null
                val completed = LabBridge.chat(token, body) { e ->
                    withContext(Dispatchers.Main) {
                        when(e.optString("type")) {
                            "stage" -> { state.stage = e.optString("stage"); state.restored = e.optBoolean("restored"); if(e.has("source"))state.lastRoute=e.optString("source") }
                            "proposal" -> { candidate = AgentProposal.parse(e, state.selected, request) }
                            "delta" -> {
                                if (state.firstMs == null) state.firstMs = SystemClock.elapsedRealtime()-started
                                state.stage = "receiving"; state.reply += e.getString("text")
                            }
                        }
                    }
                }
                state.totalMs = SystemClock.elapsedRealtime()-started
                if (completed) { state.complete(prompt, state.reply); state.proposal = candidate; state.sent = ""; state.reply = ""; state.stage = "done" }
                else { state.stage = "stopped"; state.prompt = prompt }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state.error = e.message ?: "Bridge error"; state.prompt = prompt; state.stage = "failed" }
            finally { state.busy = false; state.stopping = false }
        }
    }
    Column(modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth(),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) { Column(Modifier.padding(horizontal=8.dp,vertical=4.dp),verticalArrangement=Arrangement.spacedBy(0.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            ModuleIcon("ai",Icons.Outlined.SmartToy,Modifier.size(34.dp))
            Column(Modifier.weight(1f)) {
                Text("Nexus Codex",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
                Text(if(state.connected) tr("مرتبط بالجسر","Bridge paired") else tr("غير مرتبط","Not paired"),style=MaterialTheme.typography.labelSmall,color=if(state.connected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                if(state.connected) TechnicalText(if(state.localOnly)tr("محلي فقط · دون استدعاء Codex","Local only · no Codex turn") else state.model + " · " + state.effort + if (state.fast) " · Fast" else "",style=MaterialTheme.typography.labelSmall)
            }
            if(state.busy) CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(enabled = !state.busy && !state.agentBusy, onClick = { history = true }) { Text(tr("الجلسات", "Chats")) }
            TextButton(enabled = !state.busy && !state.agentBusy && state.sessions.size < 8, onClick = { state.newChat() }) { Text(tr("+ جديدة", "+ New")) }
            TextButton(enabled = !state.busy && !state.agentBusy && state.connected && !state.localOnly, onClick = { settings = true }) { Text(tr("النموذج", "Model")) }
            if (state.connected) TextButton(enabled = !state.busy && !state.agentBusy, onClick = { state.disconnect() }) { Text(tr("فصل", "Disconnect")) }
        }
        if (!state.connected) Text(tr("مختبر محلي", "Local lab"), style = MaterialTheme.typography.labelSmall)
        if(state.connected) Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(state.localOnly)tr("الأدوات المحلية","Local tools")else tr("Codex عند الحاجة","Codex when needed"),Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
            TextButton(enabled=!state.busy&&!state.agentBusy,onClick={
                if(!state.localOnly){state.localOnly=true;state.fast=false}else{
                    state.busy=true;state.error="";scope.launch{
                        try{state.enableCodex()}catch(e:CancellationException){throw e}catch(e:Exception){state.error=e.message?: "Codex unavailable"}finally{state.busy=false}
                    }
                }
            }){Text(if(state.localOnly)tr("تفعيل Codex","Enable Codex")else tr("محلي فقط","Local only"))}
        }
        }}
        if (!state.connected) {
            Text(tr("مختبر نصي فقط. لا تستخدم بيانات حساسة. المحادثات تحفظ محلياً.", "Text-only lab. No sensitive data. Chats are stored locally."), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pairingInput, { pairingInput = it.trim().take(128) }, Modifier.weight(1f),
                    singleLine = true, enabled = !state.busy, visualTransformation = PasswordVisualTransformation(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left),
                    label = { Text(if(rememberCode)tr("رمز الإعداد الدائم","Saved pairing code")else tr("رمز الربط المؤقت","Temporary pairing token")) })
                Button(enabled = !state.busy && (if(rememberCode)Regex("[0-9a-f]{64}").matches(pairingInput)else pairingInput.length>=32), onClick = {
                    state.busy = true; state.error = ""
                    scope.launch {
                        try {
                            state.pair(pairingInput,rememberCode)
                            pairingInput=""
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { state.error = e.message ?: "Connection failed" }
                        finally { state.busy = false }
                    }
                }) { Text(tr("ربط", "Connect")) }
            }
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(rememberCode,{rememberCode=it},enabled=!state.busy);Text(tr("حفظ رمز الإعداد في مخزن Android المشفر","Remember setup code in encrypted Android storage"),style=MaterialTheme.typography.bodySmall)}
            if(state.savedPairing)Row{
                TextButton(enabled=!state.busy,onClick={state.busy=true;state.error="";scope.launch{try{state.reconnectSaved()}catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("شغّل جسر Nexus أو تحقق من الربط","Start Nexus bridge or check pairing")}finally{state.busy=false}}}){Text(tr("إعادة الاتصال المحفوظ","Reconnect saved"))}
                TextButton(enabled=!state.busy,onClick={state.busy=true;scope.launch{try{state.forgetPairing()}catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("تعذر حذف الربط","Could not forget pairing")}finally{state.busy=false}}}){Text(tr("نسيان الربط","Forget pairing"))}
            }
        }
        val status = when (state.stage) {
            "connecting" -> tr("الاتصال بالمحرك", "Connecting")
            "starting" -> tr("تهيئة الجلسة", "Preparing session")
            "waiting" -> tr("بانتظار النموذج", "Waiting for model")
            "receiving" -> tr("استقبال الرد", "Receiving response")
            "stopped" -> tr("توقف الرد — لم يحفظ", "Stopped — not saved")
            "failed" -> tr("لم تكتمل الرسالة", "Turn failed")
            else -> ""
        }
        if(status.isNotEmpty() || state.restored || state.firstMs!=null) {
            val timing=buildList {
                if(status.isNotEmpty())add(status)
                if(state.restored)add(tr("سياق مستعاد","Restored context"))
                state.firstMs?.let{add(tr("أول نص ","First ")+it+" ms")}
                state.totalMs?.let{add(tr("المدة ","Total ")+it+" ms")}
            }.joinToString(" · ")
            Text(timing,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if(state.lastRoute.isNotBlank())Text(if(state.lastRoute=="local")tr("آخر طلب: محلي، دون استدعاء النموذج","Last request: local, no model call")else tr("آخر طلب: Codex","Last request: Codex"),style=MaterialTheme.typography.labelSmall)
        if (state.error.isNotBlank()) Text(state.error, color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=6.dp)) {
            if(state.current.turns.isEmpty() && state.sent.isBlank()) item {
                NexusGlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(tr("مساحة عمل الوكيل","Agent workspace"),style=MaterialTheme.typography.titleLarge)
                        Text(tr("اسأل الوكيل أو اطلب فحصاً مدعوماً. تنفيذ الأدوات يحتاج موافقتك.","Ask the agent or request a supported diagnostic. Tool execution requires your approval."),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick={state.prompt="/check adaptive"},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("اختبار التخطيط المتكيف","Test adaptive planning"))}
                        TextButton(onClick={state.prompt="/check environment"},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("اختبار خطة متعددة الخطوات","Test multi-step plan"))}
                        TextButton(onClick={state.prompt="/tools"},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("الأدوات المتاحة الآن","Available tools"))}
                        TextButton(onClick={state.prompt=tr("تعلم من جلسات التداول الورقي","learn from my paper sessions")},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("Nexus Memory · التعلم","Nexus Memory · Learning"))}
                        TextButton(onClick={state.prompt=tr("حلل آخر جلسة تداول ورقي","review my latest paper session")},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("Nexus Core · مراجعة جلسة","Nexus Core · Session research"))}
                        TextButton(onClick={state.prompt="/check api"},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text("API Anything · MCP")}
                        TextButton(onClick={state.prompt="/check api public"},enabled=state.connected&&!state.busy&&!state.agentBusy&&state.prompt.isBlank()){Text(tr("اختبار قراءة عامة","Public read test"))}
                    }
                }
            }
            itemsIndexed(state.current.turns) { _, turn ->
                TurnCard(turn.user, turn.assistant, arabic, copyUser={clipboard.setText(AnnotatedString(turn.user))}) { clipboard.setText(AnnotatedString(ChatPresentation.displayAnswer(turn.assistant))) }
            }
            if (state.sent.isNotBlank()) item {
                TurnCard(state.sent, state.reply.ifBlank { if (state.busy) tr("جاري المعالجة…", "Working…") else tr("لا يوجد رد مكتمل", "No completed response") }, arabic, streaming = state.busy, copyUser={clipboard.setText(AnnotatedString(state.sent))}) { clipboard.setText(AnnotatedString(ChatPresentation.displayAnswer(state.reply, state.busy))) }
            }
        }
        if (state.connected) AgentActionPanel(state, arabic, scope)
        Surface(Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surface,border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        if(ChatPresentation.isGmgnSnapshot(state.prompt) && !editSnapshot) {
            Column(Modifier.weight(1f)) {
                Text(tr("بيانات GMGN جاهزة للتحليل","GMGN snapshot ready"),style=MaterialTheme.typography.titleSmall)
                TextButton(onClick={editSnapshot=true},enabled=!state.busy&&!state.agentBusy){Text(tr("عرض / تحرير","View / edit"))}
            }
        } else OutlinedTextField(state.prompt, { state.prompt = it.take(4000) }, modifier = Modifier.weight(1f),
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                textDirection = if (ChatPresentation.isCommand(state.prompt)) TextDirection.Ltr else TextDirection.ContentOrLtr,
                textAlign = if (ChatPresentation.isCommand(state.prompt)) TextAlign.Left else TextAlign.Start,
                fontFamily = if (ChatPresentation.isCommand(state.prompt)) FontFamily.Monospace else FontFamily.Default
            ),
            label = { Text(tr("رسالة أو أمر", "Message or command")) }, minLines = 1, maxLines = 4, enabled = !state.busy && !state.agentBusy)
        if (state.busy && state.connected) {
            IconButton(modifier=Modifier.size(48.dp), enabled = !state.stopping && state.stage != "connecting", onClick = {
                state.stopping = true
                scope.launch {
                    try {
                        if (!LabBridge.stop(state.token, state.requestId)) state.error = tr("لم يعد الطلب نشطاً", "Request no longer active")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { state.error = e.message ?: "Stop failed" }
                    finally { state.stopping = false }
                }
            }) { Icon(Icons.Outlined.Stop,tr("إيقاف الرد","Stop response"),tint=MaterialTheme.colorScheme.error) }
        } else FilledIconButton(modifier=Modifier.size(48.dp), enabled = state.connected && !state.busy && !state.agentBusy && state.prompt.isNotBlank(), onClick = { send() }) {
            Icon(Icons.Outlined.Send,tr("إرسال","Send"),Modifier.size(22.dp))
        }
        }}
    }
    if (history) AlertDialog(onDismissRequest = { history = false },
        title = { Text(tr("المحادثات المحلية", "Local chats")) },
        text = { LazyColumn(Modifier.heightIn(max = 320.dp)) {
            item { Text(tr("الحد: 8 محادثات، آخر 12 تبادلاً لكل محادثة.", "Limit: 8 chats, last 12 exchanges per chat."), style = MaterialTheme.typography.bodySmall) }
            itemsIndexed(state.sessions) { i, s ->
                TextButton(onClick = { state.select(s.id); history = false }) { ConversationText(s.name.ifBlank { tr("محادثة ", "Chat ") + (i+1) }, style = MaterialTheme.typography.bodyMedium) }
            }
        } },
        confirmButton = { TextButton(onClick = { history = false }) { Text(tr("إغلاق", "Close")) } },
        dismissButton = { TextButton(onClick = { history = false; delete = true }) { Text(tr("حذف الحالية", "Delete current")) } })
    if (delete) AlertDialog(onDismissRequest = { delete = false }, title = { Text(tr("حذف المحادثة؟", "Delete chat?")) },
        text = { Text(tr("يحذف السجل المحلي فقط.", "Removes local transcript only.")) },
        confirmButton = { TextButton(onClick = { state.deleteChat(); delete = false }) { Text(tr("حذف", "Delete")) } },
        dismissButton = { TextButton(onClick = { delete = false }) { Text(tr("إلغاء", "Cancel")) } })
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text(tr("إعدادات النموذج", "Model settings")) },
        text = { LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(state.models) { _, m ->
                Row { RadioButton(state.model == m.id, { state.choose(m) }); TextButton(onClick = { state.choose(m) }) { TechnicalText(m.id) } }
            }
            item { HorizontalDivider(); Text(tr("مستوى التفكير", "Reasoning effort")) }
            itemsIndexed(state.models.firstOrNull { it.id == state.model }?.efforts.orEmpty()) { _, e ->
                Row { RadioButton(state.effort == e, { state.effort = e }); TextButton(onClick = { state.effort = e }) { TechnicalText(e) } }
            }
            item {
                Row { Checkbox(state.fast, { state.fast = it }, enabled = state.models.firstOrNull { it.id == state.model }?.fast == true)
                    Text(tr("Fast — قد يزيد استهلاك الحصة", "Fast — may increase usage")) }
            }
        } },
        confirmButton = { TextButton(onClick = { settings = false }) { Text(tr("تم", "Done")) } })
}

@Composable
private fun TurnCard(user: String, answer: String, arabic: Boolean, streaming: Boolean = false, copyUser: () -> Unit, copy: () -> Unit) {
    val visible = ChatPresentation.displayAnswer(answer, streaming)
    val snapshot = remember(user) { ChatPresentation.isGmgnSnapshot(user) }
    var inspectUser by remember(user) { mutableStateOf(false) }
    if(inspectUser) AlertDialog(onDismissRequest={inspectUser=false},title={Text(if(arabic)"البيانات الأصلية" else "Original data")},text={
        Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())) { TechnicalText(user) }
    },confirmButton={TextButton(onClick={inspectUser=false}){Text(if(arabic)"إغلاق" else "Close")}},dismissButton={TextButton(onClick=copyUser){Text(if(arabic)"نسخ" else "Copy")}})
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Card(Modifier.fillMaxWidth(.90f).align(Alignment.Start),shape=MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.20f))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (arabic) "أنت" else "You", style = MaterialTheme.typography.labelMedium)
                if(snapshot) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        ModuleIcon("gmgn",Icons.Outlined.Description,Modifier.size(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if(arabic)"تحليل بيانات GMGN" else "Analyze GMGN snapshot",style=MaterialTheme.typography.titleMedium)
                            Text("GMGN · "+(ChatPresentation.snapshotAction(user)?:"snapshot"),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(if(arabic)"قراءة فقط · دون تداول" else "Read only · no trades",style=MaterialTheme.typography.labelSmall)
                    TextButton(onClick={inspectUser=true}){Text(if(arabic)"عرض البيانات الأصلية" else "View original data")}
                } else ConversationText(user)
            }
        }
        NexusGlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ModuleIcon("ai",Icons.Outlined.SmartToy,Modifier.size(32.dp))
                    Text("Nexus AI",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
                }
                ConversationText(visible.ifBlank { if (arabic) "اقتراح مهمة" else "Task proposal" })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = visible.isNotBlank(), onClick = copy) { Text(if (arabic) "نسخ" else "Copy") }
                }
            }
        }
    }
}
