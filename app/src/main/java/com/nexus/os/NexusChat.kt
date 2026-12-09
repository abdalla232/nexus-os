package com.nexus.os

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.LifecycleEventObserver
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
internal data class ChatTurn(val user: String, val assistant: String, val tools: List<String> = emptyList(), val chart: String? = null, val chartOffset: Int = 0)
internal data class ChatSession(val id: String = uid(), val turns: List<ChatTurn> = emptyList()) {
    val name get() = turns.firstOrNull()?.user?.take(32) ?: ""
}
internal data class ChatModel(val id: String, val efforts: List<String>, val default: String, val fast: Boolean, val preferred: Boolean)

internal class NexusChatState(context: Context) {
    private val prefs = context.getSharedPreferences("nexus_chat_v3", Context.MODE_PRIVATE)
    private val vault = PairingVault(context)
    var compactChat by mutableStateOf(prefs.getBoolean("compact_chat",true))
        private set
    fun updateChatDensity(value:Boolean){compactChat=value;prefs.edit().putBoolean("compact_chat",value).apply()}
    var savedPairing by mutableStateOf(vault.hasSaved())
    var wantsConnection by mutableStateOf(prefs.getBoolean("auto_reconnect", savedPairing))
        private set
    var keepAlive by mutableStateOf(prefs.getBoolean("background_connection", true))
        private set
    private var useSavedConnection = savedPairing && wantsConnection
    private var preferCodex = prefs.getBoolean("resume_codex", false)
    var localOnly by mutableStateOf(true)
    var lastRoute by mutableStateOf("")
    var sessions by mutableStateOf(load())
    var selected by mutableStateOf(prefs.getString("selected_session", null)?.takeIf { id -> sessions.any { it.id==id } } ?: sessions.first().id)
    val current get() = sessions.first { it.id == selected }
    var token by mutableStateOf("")
    var prompt by mutableStateOf("")
    var skillInstallUrl by mutableStateOf<String?>(null)
    var skillSuggestedKey by mutableStateOf<String?>(null)
    var skillRunId by mutableStateOf<String?>(null)
    var attachment by mutableStateOf<ChatAttachment?>(null)
    var attachmentLoading by mutableStateOf(false)
    var reply by mutableStateOf("")
    var sent by mutableStateOf("")
    var error by mutableStateOf("")
    var connected by mutableStateOf(false)
    var busy by mutableStateOf(false)
    // Connection polling retains the operation lock but must not disable the draft editor.
    var connectionRefreshing by mutableStateOf(false)
        private set
    var firstMs by mutableStateOf<Long?>(null)
    var totalMs by mutableStateOf<Long?>(null)
    var models by mutableStateOf<List<ChatModel>>(emptyList())
    var model by mutableStateOf("")
    var effort by mutableStateOf("")
    var fast by mutableStateOf(false)
    var autoReasoning by mutableStateOf(prefs.getBoolean("auto_reasoning_v1",false))
        private set
    fun updateAutoReasoning(value:Boolean){autoReasoning=value;prefs.edit().putBoolean("auto_reasoning_v1",value).apply()}
    var lastRequestedEffort by mutableStateOf("")
    var stage by mutableStateOf("")
    var toolTrace by mutableStateOf<List<String>>(emptyList())
    var latestChart by mutableStateOf<String?>(null)
    var latestChartOffset by mutableIntStateOf(0)
    var runningTool by mutableStateOf("")
    var restored by mutableStateOf(false)
    var requestId by mutableStateOf("")
    // Metadata only: no prompt, credentials, or tool payload in the interruption marker.
    private val pendingTurnKey = "pending_chat_turn_v1"
    private val pendingPreviewKey = "pending_chat_preview_v1"
    private var lastPreviewAt = 0L
    var interruptedPreview by mutableStateOf(loadInterruptedPreview())
        private set
    var unresolvedTurn by mutableStateOf(prefs.contains(pendingTurnKey))
        private set
    var reconciliationStatus by mutableStateOf("UNCHECKED")
        private set
    var stopping by mutableStateOf(false)
    var proposal by mutableStateOf<AgentProposal?>(null)
    var agentJob by mutableStateOf<String?>(null)
    var agentBusy by mutableStateOf(false)
    var chatMissionId by mutableStateOf<String?>(null)
    var chatMissionMint by mutableStateOf("")
    var chatMissionSnapshot by mutableStateOf<JSONObject?>(null)
    var chatMissionRenew by mutableStateOf(false)
    private fun loadInterruptedPreview(): String = runCatching {
        val marker = prefs.all[pendingTurnKey] as? String ?: return@runCatching ""
        val saved = JSONObject(prefs.getString(pendingPreviewKey, "") ?: "")
        val text = saved.getString("text")
        if (saved.getString("marker") == marker && text.length <= 8000) text else ""
    }.getOrDefault("")
    private fun load(): List<ChatSession> = runCatching {
        val a = JSONArray(prefs.getString("sessions", "[]") ?: "[]")
        List(a.length()) { i ->
            val s = a.getJSONObject(i)
            val t = s.getJSONArray("turns")
            ChatSession(s.getString("id"), List(t.length()) { j ->
                val v = t.getJSONObject(j)
                val trace=v.optJSONArray("tools")
                ChatTurn(v.getString("user"), v.getString("assistant"), if(trace==null) emptyList() else List(trace.length().coerceAtMost(8)){ k -> trace.optString(k).take(160) }, v.optString("chart").takeIf{it.length in 1..24000}, v.optInt("chartOffset",0).coerceIn(0,v.getString("assistant").length))
            }.takeLast(12))
        }.take(8).ifEmpty { listOf(ChatSession()) }
    }.getOrDefault(listOf(ChatSession()))
    private fun sessionJson(rows: List<ChatSession>): String {
        val a = JSONArray()
        rows.forEach { s ->
            val t = JSONArray()
            s.turns.forEach { turn -> val trace=JSONArray(); turn.tools.forEach { trace.put(it) }; t.put(JSONObject().put("user", turn.user).put("assistant", turn.assistant).put("tools", trace).put("chart", turn.chart ?: "").put("chartOffset",turn.chartOffset.coerceIn(0,turn.assistant.length))) }
            a.put(JSONObject().put("id", s.id).put("turns", t))
        }
        return a.toString()
    }
    private fun save() {
        prefs.edit().putString("sessions", sessionJson(sessions)).apply()
    }
    // Durable before dispatch. A crash or failed write must never trigger automatic replay.
    suspend fun beginTurn(request: String, session: String): Boolean {
        if (unresolvedTurn || sessions.none { it.id == session }) return false
        unresolvedTurn = true
        reconciliationStatus = "UNCHECKED"
        interruptedPreview = ""
        lastPreviewAt = 0L
        val snapshot = sessionJson(sessions)
        return withContext(Dispatchers.IO) {
            prefs.edit().putString("sessions", snapshot).putString("selected_session", session)
                .putString(pendingTurnKey, "$request:$session").remove(pendingPreviewKey).commit()
        }
    }
    // Private local preview only; not a completed turn and never included in model history.
    suspend fun checkpointTurn(request: String, session: String, answer: String, force: Boolean = false) {
        val marker = "$request:$session"
        if (!unresolvedTurn || prefs.all[pendingTurnKey] != marker) return
        val text = answer.take(8000)
        if (text.isEmpty() || text == interruptedPreview) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastPreviewAt != 0L && now - lastPreviewAt < 2000L) return
        lastPreviewAt = now
        val saved = JSONObject().put("marker", marker).put("text", text).toString()
        try {
            val ok = withContext(Dispatchers.IO) {
                val previous = prefs.getString(pendingPreviewKey, null)
                val committed = prefs.edit().putString(pendingPreviewKey, saved).commit()
                if (!committed) prefs.edit().putString(pendingPreviewKey, previous).commit()
                committed
            }
            if (ok) interruptedPreview = text
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Preview failure does not authorize replay or stop streaming. */ }
    }
    suspend fun reconcileInterruptedTurn() {
        if (busy || agentBusy || !unresolvedTurn || !connected) return
        val parts = (prefs.all[pendingTurnKey] as? String).orEmpty().split(":")
        if (parts.size != 2 || parts.any { value -> runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false).not() }) {
            reconciliationStatus = "INVALID_MARKER"
            return
        }
        busy = true
        reconciliationStatus = "UNCHECKED"
        try {
            reconciliationStatus = LabBridge.turnStatus(token, parts[0], parts[1])
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { reconciliationStatus = "UNAVAILABLE" }
        finally { busy = false }
    }
    suspend fun acknowledgeInterruptedTurn() {
        if (busy || agentBusy || !unresolvedTurn || reconciliationStatus in setOf("RUNNING", "STOPPING")) return
        busy = true
        try {
            val ok = withContext(Dispatchers.IO) {
                val marker = prefs.all[pendingTurnKey] as? String ?: "unresolved"
                val preview = prefs.getString(pendingPreviewKey, null)
                val committed = prefs.edit().remove(pendingTurnKey).remove(pendingPreviewKey).commit()
                if (!committed) prefs.edit().putString(pendingTurnKey, marker).putString(pendingPreviewKey, preview).commit()
                committed
            }
            if (ok) { unresolvedTurn = false; interruptedPreview = ""; reconciliationStatus = "UNCHECKED"; error = "" }
            else error = "Unable to save acknowledgement; request remains blocked."
        } finally { busy = false }
    }
    fun select(id: String) { proposal = null; agentJob = null; selected = id; attachment=null; prefs.edit().putString("selected_session", id).apply(); sent = ""; reply = ""; prompt = ""; error = ""; stage = ""; toolTrace = emptyList(); latestChart=null; latestChartOffset=0; runningTool = ""; firstMs = null; totalMs = null; restored = false; lastRequestedEffort = ""; lastRoute = "" }
    fun newChat() {
        val s = ChatSession()
        sessions = (listOf(s) + sessions).take(8)
        select(s.id); save()
    }
    fun deleteChat(id: String = selected) {
        if (busy || agentBusy || sessions.none { it.id == id }) return
        sessions = sessions.filterNot { it.id == id }.ifEmpty { listOf(ChatSession()) }
        if (selected == id) select(sessions.first().id)
        save()
    }
    // Existing explicitly approved manual mission acknowledgements do not use the streamed-turn journal.
    fun complete(user: String, answer: String, tools: List<String> = emptyList(), chart: String? = null) {
        sessions = sessions.map { if (it.id == selected) it.copy(turns = (it.turns + ChatTurn(user, answer.take(8000), tools.takeLast(8), chart?.takeIf{it.length<=24000})).takeLast(12)) else it }
        save()
    }
    suspend fun completeJournaled(request: String, session: String, user: String, answer: String, tools: List<String> = emptyList(), chart: String? = null, chartOffset: Int = 0): Boolean {
        if (!unresolvedTurn || prefs.getString(pendingTurnKey, null) != "$request:$session" ||
            sessions.none { it.id == session }) return false
        val next = sessions.map { if (it.id == session) it.copy(turns = (it.turns + ChatTurn(user, answer.take(8000), tools.takeLast(8), chart?.takeIf{it.length<=24000}, chartOffset.coerceIn(0, minOf(8000,answer.length)))).takeLast(12)) else it }
        val snapshot = sessionJson(next)
        val previous = sessionJson(sessions)
        // One preference transaction: completed history and marker clearance cannot be split.
        val ok = withContext(Dispatchers.IO) {
            val preview = prefs.getString(pendingPreviewKey, null)
            val committed = prefs.edit().putString("sessions", snapshot).remove(pendingTurnKey).remove(pendingPreviewKey).commit()
            if (!committed) {
                // SharedPreferences can change its in-memory map even when disk commit fails.
                // Restore the conservative marker and prior history before any later edit.
                prefs.edit().putString("sessions", previous).putString(pendingTurnKey, "$request:$session").putString(pendingPreviewKey, preview).commit()
            }
            committed
        }
        if (ok) { sessions = next; unresolvedTurn = false; interruptedPreview = ""; reconciliationStatus = "UNCHECKED" }
        return ok
    }
    fun reloadRecoveredChats() {
        check(!busy && !agentBusy)
        sessions=load()
        select(sessions.first().id)
        disconnect()
    }
    private fun saveModel(){
        prefs.edit().putString("preferred_model",model).putString("preferred_effort",effort)
            .putBoolean("preferred_fast",fast).apply()
    }
    fun choose(m: ChatModel) { model = m.id; effort = m.default; fast = false; saveModel() }
    fun chooseEffort(value:String){effort=value;saveModel()}
    fun chooseFast(value:Boolean){fast=value;saveModel()}
    fun localMode(){
        preferCodex=false; prefs.edit().putBoolean("resume_codex",false).apply()
        localOnly=true;fast=false
    }
    fun setBackgroundEnabled(value:Boolean){
        keepAlive=value;prefs.edit().putBoolean("background_connection",value).apply()
    }
    private fun setReconnect(value:Boolean){
        wantsConnection=value;prefs.edit().putBoolean("auto_reconnect",value&&useSavedConnection).apply()
    }
    suspend fun pair(code:String, rememberCode:Boolean){
        val bearer=if(rememberCode) SavedBridgePairing.connect(code) else code
        LabBridge.health(bearer)
        if(rememberCode){
            withContext(Dispatchers.IO){vault.save(code)}
            savedPairing=true
        }
        token=bearer; connected=true; localOnly=true; models=emptyList();model="";effort="";fast=false
        useSavedConnection=rememberCode;setReconnect(true)
        if(rememberCode && preferCodex) restoreCodex()
    }
    suspend fun reconnectSaved(){
        val key=withContext(Dispatchers.IO){vault.read()}?:error("Saved pairing missing")
        val bearer=SavedBridgePairing.connect(key)
        LabBridge.health(bearer)
        token=bearer; connected=true; useSavedConnection=true; setReconnect(true)
        if(preferCodex) restoreCodex() else {localOnly=true;models=emptyList();model="";effort="";fast=false}
    }
    private suspend fun restoreCodex(){
        localOnly=true
        try{enableCodex()}catch(e:CancellationException){throw e}
        catch(_:Exception){error="Codex not ready; saved connection retained."}
    }
    suspend fun enableCodex(){
        check(connected)
        val rows=LabBridge.models(token)
        val chosen=rows.firstOrNull{it.id==prefs.getString("preferred_model",null)}
            ?:rows.firstOrNull{it.preferred}?:rows.first()
        models=rows;model=chosen.id
        effort=prefs.getString("preferred_effort",null)?.takeIf{it in chosen.efforts}?:chosen.default
        fast=chosen.fast&&prefs.getBoolean("preferred_fast",false)
        localOnly=false;preferCodex=true;saveModel()
        prefs.edit().putBoolean("resume_codex",true).apply()
    }
    suspend fun refreshConnection(){
        if(!wantsConnection||busy||agentBusy)return
        connectionRefreshing=true
        busy=true
        try{
            if(connected){
                try{LabBridge.health(token)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){connected=false;token="";localOnly=true;models=emptyList();model="";effort="";fast=false}
            }
            if(!connected&&useSavedConnection&&savedPairing){error="";reconnectSaved()}
            else if(connected&&preferCodex&&localOnly){error="";restoreCodex()}
            else if(!connected&&!useSavedConnection){
                setReconnect(false)
                error="Temporary pairing expired; use encrypted saved pairing."
            }
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error="Bridge unavailable; saved pairing retained. Start Termux bridge."}
        finally{busy=false;connectionRefreshing=false}
    }
    suspend fun forgetPairing(){
        disconnect()
        preferCodex=false;prefs.edit().remove("resume_codex").apply()
        withContext(Dispatchers.IO){vault.forget()}
        savedPairing=false
    }
    fun disconnect(){
        setReconnect(false)
        connected=false;token="";proposal=null;agentJob=null;localOnly=true
        chatMissionRenew=false;chatMissionId=null;chatMissionSnapshot=null;chatMissionMint=""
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
    suspend fun health(token:String,requireAttachments:Boolean=false)=withContext(Dispatchers.IO){
        val c=connection("/health",token)
        try{
            c.readTimeout=3000
            check(c.responseCode==200){"Bridge HTTP "+c.responseCode}
            val info=JSONObject(c.inputStream.bufferedReader().use{it.readText()})
            check(info.optString("service")=="nexus-lab-v2"&&info.optBoolean("local_only_supported")){"Update Nexus bridge to Build 43"}
            if(requireAttachments)check(info.optBoolean("chat_attachments_v1")){"Update the Termux bridge to support attachments"}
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
    suspend fun turnStatus(token: String, id: String, session: String): String = withContext(Dispatchers.IO) {
        val c = connection("/chat/status", token)
        try {
            c.readTimeout = 5000
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val bytes = JSONObject().put("id", id).put("session", session).toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }
            if (c.responseCode == 404) return@withContext "UNSUPPORTED"
            check(c.responseCode == 200)
            val result = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            check(result.optString("scope") in setOf("bridge_process", "bridge_persistent") && result.has("response_recoverable") && !result.getBoolean("response_recoverable"))
            result.getString("status").also {
                check(it in setOf("RUNNING", "STOPPING", "COMPLETED_ON_BRIDGE", "STOPPED_ON_BRIDGE", "FAILED_OR_INTERRUPTED", "UNKNOWN"))
            }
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
            val c = connection(if(body.has("attachment")) "/chat/attached" else "/chat", token)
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
                            "stage", "proposal", "chart" -> {flush();event(e)}
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                false
            } finally { c.disconnect() }
        }
}

@Composable
internal fun NexusChat(state: NexusChatState, arabic: Boolean, scope: CoroutineScope, modifier: Modifier = Modifier, onHome: () -> Unit = {}, onSettings: () -> Unit = {}, openModule: (String) -> Unit = {}) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    val list = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val attachmentContext=LocalContext.current.applicationContext
    var skillCandidates by remember{mutableStateOf<List<SkillRouteCandidate>>(emptyList())}
    var suggestedSkills by remember{mutableStateOf<List<SkillRouteCandidate>>(emptyList())}
    LaunchedEffect(Unit){
        try{skillCandidates=withContext(Dispatchers.IO){InstalledSkillStore(attachmentContext).load().map{SkillRouteCandidate(it.key,it.name,it.description,it.enabled)}}}
        catch(e:CancellationException){throw e}
        catch(_:Exception){skillCandidates=emptyList()}
    }
    LaunchedEffect(state.prompt,skillCandidates,state.attachment,state.selected){
        suggestedSkills=emptyList()
        if(state.attachment==null&&state.prompt.isNotBlank()){
            delay(350)
            suggestedSkills=SkillRouting.rank(state.prompt,skillCandidates)
        }
    }
    var pickerOwner by rememberSaveable { mutableStateOf<String?>(null) }
    val attachmentPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val owner=pickerOwner;pickerOwner=null
        if(uri!=null&&owner==state.selected&&!state.attachmentLoading&&!state.unresolvedTurn&&!state.agentBusy&&(!state.busy||state.connectionRefreshing)){
            state.attachmentLoading=true
            scope.launch{
                try{
                    val picked=withContext(Dispatchers.IO){ChatAttachmentReader.read(attachmentContext,uri)}
                    if(state.selected==owner&&!state.unresolvedTurn&&!state.agentBusy&&(!state.busy||state.connectionRefreshing)){state.attachment=picked;state.error=""}
                }catch(e:CancellationException){throw e}
                catch(_:Exception){state.error=tr("تعذر قراءة المرفق. اختر JPG أو PNG أو ملف UTF-8 ضمن الحجم المسموح.","Cannot read attachment. Select a supported JPG, PNG or UTF-8 file within limits.")}
                finally{state.attachmentLoading=false}
            }
        }
    }
    var smartMemoryDraft by remember(state.selected) { mutableStateOf<String?>(null) }
    val lastOwnerMessage=state.current.turns.lastOrNull()?.user.orEmpty()
    val memorySuggestion=remember(lastOwnerMessage){AutomaticMemoryRules.suggest(lastOwnerMessage)}
    var settings by remember { mutableStateOf(false) }
    var connectionDialog by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    var forgeEvidence by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var editSnapshot by remember(state.selected) { mutableStateOf(false) }
    var rememberCode by remember { mutableStateOf(true) }
    var pairingInput by remember { mutableStateOf("") }
    var pendingMission by remember { mutableStateOf<TokenMissionCommand?>(null) }
    var pendingShrine by remember { mutableStateOf<List<String>?>(null) }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var foreground by remember(lifecycle){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))}
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,event->
            if(event==Lifecycle.Event.ON_START)foreground=true
            if(event==Lifecycle.Event.ON_STOP){foreground=false;state.chatMissionRenew=false}
        }
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer);foreground=false;state.chatMissionRenew=false}
    }
    LaunchedEffect(state.chatMissionId,state.token,foreground,state.chatMissionRenew){
        val id=state.chatMissionId?:return@LaunchedEffect
        if(!foreground||!state.connected)return@LaunchedEffect
        do{
            try{
                val body=JSONObject().put("session",id).put("mint",state.chatMissionMint).put("frame",15)
                if(state.chatMissionRenew)body.put("lease",true)
                val result=marketBridgeRequest(state.token,"market/status",body)
                if(result.optJSONObject("last_session")?.optString("id")!=id)break
                state.chatMissionSnapshot=result
                if(!result.optBoolean("active")){state.chatMissionRenew=false;break}
            }catch(e:CancellationException){throw e}catch(e:Exception){state.error=e.message?:"Mission status unavailable";state.chatMissionRenew=false;break}
            delay(1500)
        }while(isActive)
    }
    LaunchedEffect(state.prompt) { if(state.prompt.isBlank()) editSnapshot=false }
    LaunchedEffect(state.sent,state.selected,state.current.turns.size,state.proposal,state.agentJob,state.agentBusy,state.chatMissionId,state.toolTrace.isNotEmpty(),state.runningTool.isNotBlank()){
        val count=state.current.turns.size+(if(state.sent.isNotBlank())1 else 0)+(if(state.connected&&(state.proposal!=null||state.agentJob!=null||state.agentBusy))1 else 0)+(if(state.chatMissionSnapshot!=null)1 else 0)+(if(state.toolTrace.isNotEmpty()||state.runningTool.isNotBlank())1 else 0)
        if(count>0)list.scrollToItem(count-1)
    }
    // Follow streaming only while the reader remains near the bottom.
    LaunchedEffect(state.reply,state.latestChart){
        if(state.busy&&state.sent.isNotBlank()&&!list.isScrollInProgress){
            val info=list.layoutInfo
            val last=info.visibleItemsInfo.lastOrNull()
            if(last!=null&&last.index==info.totalItemsCount-1&&last.offset+last.size-info.viewportEndOffset<240){
                list.scrollToItem(last.index,(last.size-info.viewportSize.height).coerceAtLeast(0))
            }
        }
    }
    fun send() {
        val attachment=state.attachment
        val prompt = state.prompt.trim().ifBlank{if(attachment!=null)tr("حلل المرفق المرسل.","Analyze the selected attachment.")else ""}
        if (prompt.isBlank() || state.busy || state.agentBusy || state.attachmentLoading || !state.connected) return
        val runId=if(attachment==null&&!state.unresolvedTurn)Regex("^/skill run ([a-z0-9][a-z0-9-]{0,39})$").matchEntire(prompt)?.groupValues?.get(1)else null
        if(runId!=null){state.skillRunId=runId;state.prompt="";openModule("skills");return}
        val skillUrl=if(attachment==null&&!state.unresolvedTurn)SkillInstallRules.requestedUrl(prompt)else null
        if(skillUrl!=null){state.skillInstallUrl=skillUrl;state.prompt="";openModule("skills");return}
        if(attachment!=null&&state.localOnly){state.error=tr("فعّل Codex لإرسال المرفقات.","Enable Codex to send attachments.");return}
        if(attachment!=null&&prompt.startsWith("/")){state.error=tr("استخدم طلباً نصياً عادياً مع المرفق.","Use an ordinary text request with an attachment.");return}
        if (state.unresolvedTurn) {
            state.error = tr("راجع الطلب السابق قبل إرسال طلب جديد","Review the previous request before sending another.")
            return
        }
        if(prompt=="/shrine"||prompt.startsWith("/shrine ")){
            val mints=prompt.split(Regex("\\s+")).drop(1)
            if(mints.size !in 1..2||mints.distinct().size!=mints.size||!mints.all{validSolanaMint(it)}){state.error=tr("استخدم /shrine ثم عقد عملة أو عملتين","Use /shrine followed by one or two mint addresses");return}
            pendingShrine=mints;return
        }
        // Keep explicit slash commands for their original manual mission flows.
        // Ordinary Codex monitoring requests go through the Shrine chat tools.
        val shrineConversation=!state.localOnly&&!prompt.startsWith("/")&&(
            prompt.contains("shrine",ignoreCase=true)||prompt.contains("شراين")||prompt.contains("شرين")||
            Regex("^(راقب|ارصد|أرصد|monitor|observe|watch)(?:\\s|$)",RegexOption.IGNORE_CASE).containsMatchIn(prompt))
        val mission=if(shrineConversation||attachment!=null)null else tokenMissionCommand(prompt)
        if(mission!=null){pendingMission=mission;return}
        val past = JSONArray()
        state.current.turns.forEach { past.put(JSONObject().put("user", it.user).put("assistant", it.assistant)) }
        val request = uid()
        val session = state.selected
        val chosenModel=state.models.firstOrNull{it.id==state.model}
        val route=ModelRouter.choose(state.autoReasoning,state.localOnly,attachment!=null,prompt,chosenModel?.efforts.orEmpty(),state.effort,chosenModel?.default.orEmpty())
        val requestedEffort=if(state.localOnly)"" else route.effort
        val body = JSONObject().put("id", request).put("session", session)
            .put("prompt", prompt).put("history", past).put("model", if(state.localOnly)"" else state.model)
            .put("effort", requestedEffort).put("tier", if (state.fast && !state.localOnly) "priority" else "default").put("local_only",state.localOnly)
        val displayPrompt=if(attachment==null)prompt else (prompt.take(3800)+"\n["+tr("مرفق","Attachment")+": "+attachment.name+"]").take(4000)
        val token = state.token
        state.proposal = null
        state.agentJob = null
        state.lastRequestedEffort=requestedEffort
        state.requestId = request; state.sent = displayPrompt; state.prompt = ""; state.reply = ""; state.error = ""
        state.toolTrace = emptyList(); state.latestChart=null; state.latestChartOffset=0; state.runningTool = ""; state.lastRoute=""; state.stage = "connecting"; state.restored = false; state.busy = true; state.firstMs = null; state.totalMs = null
        val started = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                if(attachment!=null){
                    // Confirm the matching bridge before recording an in-flight turn.
                    // Failed preflight leaves the draft intact and sends no chat request.
                    try{
                        LabBridge.health(token,requireAttachments=true)
                        val encoded=withContext(Dispatchers.IO){attachment.json()}
                        body.put("attachment",encoded)
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){
                        state.prompt=prompt;state.sent="";state.stage="failed"
                        state.error=tr("لم يُرسل المرفق. تحقق من تشغيل السيرفر المحدث ثم أعد المحاولة.","Attachment not sent. Check the updated bridge and try again.")
                        return@launch
                    }
                }
                if (!state.beginTurn(request, session)) {
                    state.error = tr("تعذر حفظ حالة الطلب؛ لم يُرسل","Could not persist request state; not sent.")
                    state.prompt = prompt
                    state.stage = "failed"
                    return@launch
                }
                var candidate: AgentProposal? = null
                val completed = LabBridge.chat(token, body) { e ->
                    withContext(Dispatchers.Main) {
                        when(e.optString("type")) {
                            "chart" -> {
                                val raw = e.toString()
                                if(raw.length<=24000&&validatedChatChart(raw)!=null){
                                    state.latestChartOffset=state.reply.length
                                    state.latestChart=raw
                                }
                            }
                            "stage" -> {
                                state.stage = e.optString("stage")
                                if(e.has("restored")) state.restored = e.optBoolean("restored")
                                if(e.has("source"))state.lastRoute=e.optString("source")
                                if(state.stage=="tool_running") state.runningTool=e.optString("tool").take(80)
                                if(state.stage=="tool_done"){
                                    val name=e.optString("tool").take(80)
                                    val failure=e.optString("error").take(64)
                                    val suffix=if(failure.isBlank()) "" else " — "+failure
                                    state.toolTrace=(state.toolTrace + ((if(e.optBoolean("success")) "✓ " else "✗ ")+name+suffix)).takeLast(8)
                                    state.runningTool=""
                                }
                            }
                            "proposal" -> { candidate = AgentProposal.parse(e, state.selected, request) }
                            "delta" -> {
                                if (state.firstMs == null) state.firstMs = SystemClock.elapsedRealtime()-started
                                state.stage = "receiving"; state.reply += e.getString("text")
                                state.checkpointTurn(request, session, state.reply)
                            }
                        }
                    }
                }
                state.totalMs = SystemClock.elapsedRealtime()-started
                state.checkpointTurn(request, session, state.reply, force = true)
                if (completed) {
                    if (state.completeJournaled(request, session, displayPrompt, state.reply, state.toolTrace, state.latestChart, state.latestChartOffset)) {
                        state.toolTrace=emptyList(); state.latestChart=null; state.latestChartOffset=0; state.attachment=null; state.proposal = candidate
                        state.sent = ""; state.reply = ""; state.stage = "done"
                    } else {
                        state.error = tr("تعذر تأكيد حفظ الرد؛ راجع الحالة قبل إعادة الطلب","Response storage not confirmed; review before retrying.")
                        state.stage = "failed"
                    }
                } else { state.stage = "stopped"; state.prompt = prompt }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state.checkpointTurn(request, session, state.reply, force = true); state.error = e.message ?: "Bridge error"; state.prompt = prompt; state.stage = "failed" }
            finally { state.busy = false; state.stopping = false; state.runningTool = "" }
        }
    }
    val c = MaterialTheme.colorScheme
    val compact=state.compactChat
    val idle = !state.busy && !state.agentBusy
    val draftEditable = !state.agentBusy && (!state.busy || state.connectionRefreshing)
    val status = when(state.stage){
        "connecting" -> tr("جارٍ الاتصال","Connecting")
        "starting" -> tr("تهيئة الطلب","Preparing request")
        "waiting" -> tr("جارٍ التفكير","Thinking")
        "receiving" -> tr("جارٍ الرد","Responding")
        "tool_running" -> tr("جارٍ تنفيذ الأداة","Running tool") + ": " + state.runningTool
        "tool_done" -> tr("جارٍ تحليل نتيجة الأداة","Analyzing tool result")
        "done" -> tr("اكتمل الرد", "Response complete")
        "stopped" -> tr("تم الإيقاف","Stopped")
        "failed" -> tr("تعذر إكمال الطلب","Request failed")
        else -> ""
    }
    fun switchMode(){
        if(!idle || !state.connected)return
        if(!state.localOnly){state.localMode();return}
        state.busy=true;state.error=""
        scope.launch{
            try{state.enableCodex()}catch(e:CancellationException){throw e}
            catch(e:Exception){state.error=e.message?:"Codex unavailable"}
            finally{state.busy=false}
        }
    }
    Column(modifier.padding(bottom=if(compact)2.dp else 6.dp),verticalArrangement=Arrangement.spacedBy(if(compact)2.dp else 4.dp)){
        NexusGlassCard(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min=if(compact)48.dp else 52.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick={history=true},enabled=idle){Icon(Icons.Outlined.Menu,tr("المحادثات","Chats"))}
                TextButton(onClick={if(!state.connected)connectionDialog=true else menu=true},modifier=Modifier.weight(1f),enabled=idle){
                    Column(horizontalAlignment=Alignment.Start,modifier=Modifier.weight(1f,false)){
                        Text("Nexus Codex",style=if(compact)MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,color=c.onSurface,maxLines=1)
                        Text(if(!state.connected)tr("غير متصل","Offline")else if(state.localOnly)tr("محلي","Local")else state.model+" · "+if(state.autoReasoning)tr("تفكير تلقائي","Auto reasoning")else state.effort,
                            color=if(state.connected)c.onSurfaceVariant else c.error,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.KeyboardArrowDown,null,tint=c.onSurfaceVariant,modifier=Modifier.size(18.dp))
                }
                IconButton(onClick={state.newChat()},enabled=idle&&state.sessions.size<8){Icon(Icons.Outlined.Add,tr("محادثة جديدة","New chat"))}
                Box{
                    IconButton(onClick={menu=true},enabled=idle){Icon(Icons.Outlined.MoreVert,tr("المزيد","More"))}
                    DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                        DropdownMenuItem(text={Text(tr("الاتصال","Connection"))},onClick={menu=false;connectionDialog=true})
                        DropdownMenuItem(text={Text(if(state.localOnly)tr("تفعيل Codex","Enable Codex")else tr("محلي فقط","Local only"))},enabled=state.connected&&idle,onClick={menu=false;switchMode()})
                        DropdownMenuItem(text={Text(tr("النموذج والتفكير","Model & reasoning"))},enabled=state.connected&&!state.localOnly,onClick={menu=false;settings=true})
                        DropdownMenuItem(text={Text(tr("الأدوات والمهارات","Tools & skills"))},onClick={menu=false;tools=true})
                        DropdownMenuItem(text={Text(tr("الملفات والاختبارات في Forge","Files & tests in Forge"))},onClick={menu=false;forgeEvidence=true})
                        DropdownMenuItem(text={Text(tr("سجل المهام ونتائجها","Job history & results"))},onClick={menu=false;openModule("jobs")})
                        DropdownMenuItem(text={Text(tr("ذاكرة المشاريع","Project Memory"))},onClick={menu=false;openModule("memory")})
                        DropdownMenuItem(text={Text(tr("الذاكرة الذكية","Smart memory"))},onClick={menu=false;smartMemoryDraft=state.prompt})
                        DropdownMenuItem(text={Text(if(compact)tr("عرض مريح أكبر","Comfortable view")else tr("عرض مدمج","Compact view"))},onClick={state.updateChatDensity(!compact);menu=false})
                        HorizontalDivider()
                        DropdownMenuItem(text={Text(tr("الرئيسية","Home"))},onClick={menu=false;onHome()})
                        DropdownMenuItem(text={Text(tr("إعدادات Nexus","Nexus settings"))},onClick={menu=false;onSettings()})
                    }
                }
            }
        }
        if (state.unresolvedTurn && idle) {
            NexusGlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(tr("طلب سابق غير محسوم","Previous request unresolved"),style=MaterialTheme.typography.titleSmall)
                    Text(tr("ربما نُفذت أدوات قبل الانقطاع. تحقق من حالة المحركات وسجل المهام. لن يُعاد الطلب تلقائياً. المتابعة لا تعني تأكيد النتيجة أو إيقاف المهمة البعيدة.","Tools may have run before the interruption. Check engine status and job history. The request will not be replayed automatically. Continuing does not confirm the outcome or stop a remote task."),style=MaterialTheme.typography.bodySmall)
                    val statusLabel = when(state.reconciliationStatus){
                        "RUNNING" -> tr("كان الطلب قيد التنفيذ عند الفحص","Request was running at last check")
                        "STOPPING" -> tr("كان إيقاف الطلب جارياً عند الفحص","Stop was pending at last check")
                        "COMPLETED_ON_BRIDGE" -> tr("اكتمل على المحرك؛ الرد غير قابل للاستعادة","Completed on bridge; reply not recoverable")
                        "STOPPED_ON_BRIDGE" -> tr("أبلغ المحرك عن إيقاف الطلب","Bridge reported stopped")
                        "FAILED_OR_INTERRUPTED" -> tr("فشل أو انقطع؛ تحقق من آثار الأدوات","Failed or interrupted; inspect tool effects")
                        "UNKNOWN" -> tr("لا يوجد سجل مطابق متاح؛ النتيجة غير معروفة","No matching receipt available; outcome unknown")
                        "UNSUPPORTED" -> tr("نسخة المحرك لا تدعم فحص الطلب","Bridge version does not support request status")
                        "UNAVAILABLE" -> tr("تعذر فحص المحرك","Bridge status unavailable")
                        "INVALID_MARKER" -> tr("معرّف الطلب غير صالح","Invalid request marker")
                        else -> tr("لم تُفحص حالة المحرك بعد","Bridge status not checked")
                    }
                    Text(statusLabel, style=MaterialTheme.typography.bodySmall)
                    if(state.interruptedPreview.isNotEmpty()){
                        Text(tr("آخر جزء محفوظ محلياً — ليس رداً مكتملاً","Last locally saved preview — not a completed reply"),style=MaterialTheme.typography.labelMedium)
                        Text(state.interruptedPreview,maxLines=3,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                        TextButton(onClick={clipboard.setText(AnnotatedString(state.interruptedPreview))}){
                            Text(tr("نسخ الجزء المحفوظ","Copy saved preview"))
                        }
                    }
                    TextButton(enabled=state.connected,onClick={scope.launch{state.reconcileInterruptedTurn()}}){
                        Text(tr("فحص حالة الطلب في Termux","Check request status in Termux"))
                    }
                    TextButton(enabled=state.reconciliationStatus !in setOf("RUNNING","STOPPING"),onClick={scope.launch{state.acknowledgeInterruptedTurn()}}){
                        Text(tr("فهمت، متابعة دون إعادة الطلب","I understand, continue without replay"))
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=list,verticalArrangement=Arrangement.spacedBy(if(compact)10.dp else 20.dp),contentPadding=PaddingValues(top=if(compact)6.dp else 16.dp,bottom=if(compact)8.dp else 18.dp)){
            if(state.current.turns.isEmpty()&&state.sent.isBlank())item{
                NexusGlassCard(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)){
                    ModuleIcon("ai", Icons.Outlined.SmartToy, Modifier.size(48.dp))
                    Text(tr("بماذا يمكنني مساعدتك؟","How can I help?"),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
                    Text(tr("تحليل السوق، البحث، الأدوات والمهام المحلية.","Market research, analysis and local tools."),style=MaterialTheme.typography.bodyMedium,color=c.onSurfaceVariant,textAlign=TextAlign.Center)
                    TextButton(onClick={if(state.connected)tools=true else connectionDialog=true}){Text(if(state.connected)tr("استكشف الأدوات","Explore tools")else tr("اتصل بالمحرك","Connect engine"))}
                    }
                }
            }
            itemsIndexed(state.current.turns){_,turn->
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TurnCard(turn.user,turn.assistant,arabic,compact=compact,trace=turn.tools,chart=turn.chart,chartOffset=turn.chartOffset,copyUser={clipboard.setText(AnnotatedString(turn.user))}){clipboard.setText(AnnotatedString(ChatPresentation.displayAnswer(turn.assistant)))}
                }
            }
            if(state.sent.isNotBlank())item{
                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TurnCard(state.sent,if(state.latestChart!=null)state.reply else state.reply.ifBlank{if(state.busy)status.ifBlank{tr("جارٍ المعالجة…","Working…")}else tr("لا يوجد رد مكتمل","No completed response")},arabic,streaming=state.busy,compact=compact,chart=state.latestChart,chartOffset=state.latestChartOffset,copyUser={clipboard.setText(AnnotatedString(state.sent))}){clipboard.setText(AnnotatedString(ChatPresentation.displayAnswer(state.reply,state.busy)))}
                }
            }
            if(state.toolTrace.isNotEmpty() || state.runningTool.isNotBlank()) item(key="live-tool-trace"){
                NexusGlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("تنفيذ أدوات المحادثة","Chat tool execution"), style = MaterialTheme.typography.titleSmall)
                        state.toolTrace.forEach { entry ->
                            TechnicalText(entry)
                        }
                        if (state.runningTool.isNotBlank()) NexusStatus(
                            tr("جارٍ التنفيذ · ", "Running · ") + state.runningTool, loading = true)
                    }
                }
            }
            state.chatMissionSnapshot?.let{mission->item(key="market-mission"){
                AgentMissionCard(mission,arabic,state.agentBusy){
                    val id=state.chatMissionId
                    if(id!=null&&!state.agentBusy&&state.connected){
                        state.chatMissionRenew=false;state.agentBusy=true
                        scope.launch{try{state.chatMissionSnapshot=marketBridgeRequest(state.token,"market/stop",JSONObject().put("session",id))}
                            catch(e:CancellationException){throw e}catch(e:Exception){state.error=e.message?:"Stop not confirmed; lease expires"}finally{state.agentBusy=false}}
                    }
                }
            }}
            if(state.connected&&(state.proposal!=null||state.agentJob!=null||state.agentBusy))item(key="agent-action"){
                AgentActionPanel(state,arabic,scope)
            }
        }
        if(state.busy||status.isNotEmpty()||state.lastRoute.isNotBlank()){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                if(state.busy)CircularProgressIndicator(Modifier.size(12.dp),strokeWidth=1.5.dp)
                Text(buildList{
                    if(status.isNotEmpty())add(status)
                    if(state.lastRoute.isNotBlank())add(if(state.lastRoute=="local")tr("محلي","Local")else "Codex")
                    if(state.lastRoute=="codex"&&state.lastRequestedEffort.isNotBlank())add(state.lastRequestedEffort)
                    state.totalMs?.let{add(String.format(java.util.Locale.US,"%.1f s",it/1000.0))}
                }.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant,maxLines=1)
            }
        }
        if(state.error.isNotBlank()){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                Text(if(state.error.contains("Failed to connect",true)||state.error.contains("Connection refused",true))tr("المحرك المحلي غير متاح. تحقق من تشغيل الجسر.","Local engine unavailable. Check the bridge.")else state.error,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=c.error,maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={connectionDialog=true},enabled=idle){Text(tr("الاتصال","Connect"))}
            }
        }
        if(!state.connected){
            TextButton(onClick={connectionDialog=true},enabled=idle,modifier=Modifier.align(Alignment.CenterHorizontally)){Text(tr("ربط المحرك لإرسال الرسائل","Connect engine to send"))}
        }
        if(memorySuggestion!=null&&!state.unresolvedTurn&&state.sent.isBlank()){
            TextButton(enabled=idle,onClick={smartMemoryDraft=state.prompt}){Text(tr("اقتراح حفظ في الذاكرة","Suggested memory to save"),style=MaterialTheme.typography.labelMedium)}
        }
        if(suggestedSkills.isNotEmpty()&&!state.unresolvedTurn&&state.attachment==null&&state.prompt.isNotBlank()){
            Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically){
                Text(tr("مهارة مقترحة","Suggested skill"),style=MaterialTheme.typography.labelSmall)
                TextButton(enabled=idle&&!state.attachmentLoading,onClick={
                    state.skillSuggestedKey=suggestedSkills.firstOrNull()?.key
                    openModule("skills")
                },modifier=Modifier.weight(1f)){Text(suggestedSkills.first().name,maxLines=1,overflow=TextOverflow.Ellipsis)}
            }
        }
        if(state.attachmentLoading)LinearProgressIndicator(Modifier.fillMaxWidth())
        state.attachment?.let{file->
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                val thumb=file.thumbnail
                if(thumb!=null)Image(thumb,contentDescription=tr("معاينة الصورة","Image preview"),modifier=Modifier.size(48.dp),contentScale=ContentScale.Fit)
                else Icon(Icons.Outlined.AttachFile,null,tint=c.primary)
                Column(Modifier.weight(1f).padding(horizontal=8.dp)){
                    Text(file.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelLarge)
                    Text(tr("سيُرسل إلى Codex عند الإرسال","Sent to Codex on Send")+" · "+((file.bytes.size+1023)/1024)+" KB",style=MaterialTheme.typography.bodySmall)
                }
                IconButton(enabled=idle&&!state.attachmentLoading,onClick={state.attachment=null}){Icon(Icons.Outlined.Close,tr("إزالة المرفق","Remove attachment"))}
            }
        }
        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(if(compact)20.dp else 28.dp),color=c.surfaceVariant,border=BorderStroke(1.dp,c.outlineVariant)){
            Row(Modifier.padding(start=if(compact)2.dp else 5.dp,end=if(compact)3.dp else 6.dp,top=if(compact)1.dp else 5.dp,bottom=if(compact)1.dp else 5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(compact)2.dp else 4.dp)){
                IconButton(onClick={tools=true},enabled=idle){Icon(Icons.Outlined.Add,tr("الأدوات","Tools"),tint=c.onSurfaceVariant)}
                IconButton(onClick={pickerOwner=state.selected;attachmentPicker.launch(arrayOf("image/jpeg","image/png","text/*","application/json","application/octet-stream"))},enabled=idle&&!state.attachmentLoading&&!state.unresolvedTurn){Icon(Icons.Outlined.AttachFile,tr("إرفاق صورة أو ملف","Attach image or file"),tint=c.onSurfaceVariant)}
                if(ChatPresentation.isGmgnSnapshot(state.prompt)&&!editSnapshot){
                    Column(Modifier.weight(1f)){
                        Text(tr("بيانات GMGN جاهزة للتحليل","GMGN snapshot ready"),style=MaterialTheme.typography.bodyMedium)
                        TextButton(onClick={editSnapshot=true},enabled=idle){Text(tr("عرض / تحرير","View / edit"))}
                    }
                }else BasicTextField(value=state.prompt,onValueChange={state.prompt=it.take(4000)},modifier=Modifier.weight(1f).padding(vertical=if(compact)7.dp else 13.dp),
                    enabled=draftEditable,minLines=1,maxLines=if(compact)4 else 5,cursorBrush=SolidColor(c.primary),
                    textStyle=(if(compact)MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=21.sp) else MaterialTheme.typography.bodyLarge).copy(color=c.onSurface,textDirection=if(ChatPresentation.isCommand(state.prompt))TextDirection.Ltr else TextDirection.ContentOrLtr,fontFamily=if(ChatPresentation.isCommand(state.prompt))FontFamily.Monospace else FontFamily.Default),
                    decorationBox={inner->Box{if(state.prompt.isEmpty())Text(tr("اسأل Nexus","Ask Nexus"),style=if(compact)MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp) else MaterialTheme.typography.bodyLarge,color=c.onSurfaceVariant);inner()}})
                if(state.busy&&!state.connectionRefreshing&&state.connected&&state.sent.isNotBlank()&&state.requestId.isNotBlank()){
                    FilledIconButton(modifier=Modifier.size(48.dp),enabled=!state.stopping&&state.stage!="connecting",onClick={
                        state.stopping=true;scope.launch{
                            try{if(!LabBridge.stop(state.token,state.requestId))state.error=tr("لم يعد الطلب نشطاً","Request no longer active")}
                            catch(e:CancellationException){throw e}catch(e:Exception){state.error=e.message?:"Stop failed"}
                            finally{state.stopping=false}
                        }
                    }){Icon(Icons.Outlined.Stop,tr("إيقاف","Stop"))}
                }else FilledIconButton(modifier=Modifier.size(48.dp),enabled=state.connected&&idle&&!state.attachmentLoading&&(state.prompt.isNotBlank()||state.attachment!=null),onClick={send()}){
                    Icon(Icons.Outlined.ArrowUpward,tr("إرسال","Send"))
                }
            }
        }
    }
    smartMemoryDraft?.let{original->
        AutomaticMemoryDialog(arabic,original,memorySuggestion,
            canInsert=idle&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&state.prompt==original,
            insert={next->
                if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&state.prompt==original){state.prompt=next;true}else false
            },close={smartMemoryDraft=null})
    }
    pendingShrine?.let{mints->AlertDialog(onDismissRequest={pendingShrine=null},title={Text("Shrine Live")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        mints.forEach{TechnicalText(it)}
        Text(tr("رصد الصفقات وتوليد الشموع لمدة تصل إلى 15 دقيقة. يستمر عند مغادرة الشاشة ما دام جسر Termux يعمل. لا تداول ولا فتح صفقات.","Observe trades and build candles for up to 15 minutes. Continues outside the screen while the Termux bridge runs. No trades or orders."))
    }},confirmButton={TextButton(enabled=idle&&state.connected,onClick={
        val command=state.prompt.trim();val owner=state.selected;val token=state.token
        pendingShrine=null;state.agentBusy=true;state.error=""
        scope.launch{
            try{
                val result=marketBridgeRequest(token,"shrine/start",JSONObject().put("mints",JSONArray(mints)).put("approved",true))
                check(result.optString("source")=="SHRINE_LIVE"&&result.optBoolean("read_only"))
                state.lastRoute="local";state.stage="done"
                if(state.selected==owner){state.complete(command,tr("تم قبول طلب رصد Shrine. تحقق من حالة الاشتراك عبر Shrine Live أو اطلب قراءة الشموع من Codex. قبول الطلب لا يعني أن البيانات وصلت بعد.","Shrine observation requested. Check subscription in Shrine Live or ask Codex to read the candles. Acceptance does not mean data has arrived."));state.prompt="";state.sent="";state.reply=""}
            }catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("تعذر بدء الرصد: ","Observation start failed: ")+(e.message?:"")}
            finally{state.agentBusy=false}
        }
    }){Text(tr("ابدأ الرصد","Start observation"))}},dismissButton={TextButton(onClick={pendingShrine=null}){Text(tr("إلغاء","Cancel"))}})}
    pendingMission?.let{mission->AlertDialog(onDismissRequest={pendingMission=null},title={Text(tr("موافقة مهمة العملة","Approve token mission"))},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        TechnicalText(mission.mint)
        Text(if(mission.goal=="paper")tr("محاكاة ورقية MOMENTUM لمجمع SOL المتحقق فقط؛ المجمعات الأخرى مراقبة دون تنفيذ.","MOMENTUM paper simulation only for verified SOL pools; other pools observation only.")else tr("مراقبة وتحليل دون صفقات.","Observation and analysis without entries."))
        Text(tr("جلسة حتى 15 دقيقة أثناء فتح المحادثة. تستخدم GMGN وRPC ومصدر X المصرح عند تفعيله. لا استدعاء Codex ولا تداول حقيقي. عند مغادرة الشاشة تنتهي مهلة الجلسة.","Up to 15 minutes while chat is open. Uses GMGN, RPC and authorized X when enabled. No Codex turn or live orders. Leaving chat lets the session lease expire."),style=MaterialTheme.typography.bodySmall)
    }},confirmButton={TextButton(enabled=idle&&foreground&&state.connected&&state.chatMissionSnapshot?.optBoolean("active")!=true,onClick={
        val command=state.prompt.trim();val owner=state.selected;val token=state.token
        pendingMission=null;state.agentBusy=true;state.error=""
        scope.launch{
            try{
                val result=marketBridgeRequest(token,"market/mission",JSONObject().put("mint",mission.mint).put("goal",mission.goal).put("approved",true))
                val id=result.optJSONObject("mission")?.optString("session").orEmpty()
                check(id.isNotBlank()&&result.optJSONObject("last_session")?.optString("id")==id)
                state.chatMissionMint=mission.mint;state.chatMissionSnapshot=result;state.chatMissionId=id
                state.chatMissionRenew=foreground&&state.connected&&state.token==token
                state.lastRoute="local";state.stage="done"
                if(state.selected==owner){state.complete(command,tr("تم قبول مهمة العملة. النتائج الفعلية تظهر في بطاقة المحرك، وليس في تقدير نصي.","Token mission accepted. Actual results appear in the engine card, not an estimated text response."));state.prompt="";state.sent="";state.reply=""}
            }catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("تعذر تأكيد بدء المهمة: ","Mission start not confirmed: ")+(e.message?:"")}
            finally{state.agentBusy=false}
        }
    }){Text(tr("ابدأ","Start"))}},dismissButton={TextButton(onClick={pendingMission=null}){Text(tr("إلغاء","Cancel"))}})}
    if(connectionDialog)AlertDialog(onDismissRequest={if(!state.busy)connectionDialog=false},title={Text(tr("اتصال Nexus","Nexus connection"))},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(state.connected){
                Text(tr("الجسر متصل. حساب Codex مستقل عن رمز الربط.","Bridge connected. Codex account is separate from pairing."),style=MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick={state.disconnect();pairingInput=""},enabled=idle){Text(tr("فصل الاتصال","Disconnect"))}
            }else{
                Text(tr("شغّل جسر Nexus في Termux، ثم أدخل الرمز الظاهر فيه.","Start Nexus bridge in Termux, then enter its pairing token."),style=MaterialTheme.typography.bodyMedium)
                OutlinedTextField(pairingInput,{pairingInput=it.trim().take(128)},singleLine=true,enabled=idle,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth(),label={Text(if(rememberCode)tr("رمز الإعداد","Setup code")else tr("رمز الربط","Pairing token"))},textStyle=MaterialTheme.typography.bodyMedium.copy(textDirection=TextDirection.Ltr))
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(rememberCode,{rememberCode=it},enabled=idle);Text(tr("ربط محفوظ مشفر (موصى به)","Encrypted saved pairing (optional)"),style=MaterialTheme.typography.bodySmall)}
                Button(enabled=idle&&(if(rememberCode)Regex("[0-9a-f]{64}").matches(pairingInput)else pairingInput.length>=32),onClick={
                    state.busy=true;state.error="";scope.launch{
                        try{state.pair(pairingInput,rememberCode);pairingInput="";connectionDialog=false}
                        catch(e:CancellationException){throw e}catch(e:Exception){state.error=e.message?:"Connection failed"}
                        finally{state.busy=false}
                    }
                },modifier=Modifier.fillMaxWidth()){Text(tr("ربط","Connect"))}
            }
            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(state.keepAlive,{state.setBackgroundEnabled(it)},enabled=idle);Text(tr("استمرار الاتصال بالخلفية","Keep connection in background"),style=MaterialTheme.typography.bodySmall)}
            if(state.savedPairing){
                TextButton(enabled=idle&&!state.connected,onClick={state.busy=true;state.error="";scope.launch{
                    try{state.reconnectSaved();if(state.connected)connectionDialog=false}
                    catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("تحقق من تشغيل الجسر والربط المحفوظ","Check bridge and saved pairing")}finally{state.busy=false}
                }}){Text(tr("إعادة الاتصال المحفوظ","Reconnect saved"))}
                TextButton(enabled=idle,onClick={state.busy=true;scope.launch{
                    try{state.forgetPairing()}catch(e:CancellationException){throw e}catch(e:Exception){state.error=tr("تعذر حذف الربط","Could not forget pairing")}finally{state.busy=false}
                }}){Text(tr("نسيان الربط","Forget pairing"))}
            }
            if(state.error.isNotBlank())Text(state.error,style=MaterialTheme.typography.bodySmall,color=c.error)
        }
    },confirmButton={TextButton(enabled=idle,onClick={connectionDialog=false}){Text(tr("تم","Done"))}})
    if(forgeEvidence) ForgeEvidenceDialog(state, arabic, onDismiss={forgeEvidence=false}, openForge={forgeEvidence=false;openModule("forge")})
    if(tools)AlertDialog(onDismissRequest={tools=false},title={Text(tr("الأدوات والمهارات","Tools & skills"))},text={
        Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){
            NexusConnection(state.connected, arabic)
            if (state.runningTool.isNotBlank()) NexusStatus(state.runningTool, loading = true)
            TextButton(onClick={tools=false;openModule("tools")}){Text(tr("أدوات Termux وحالتها","Termux tools & status"))}
            TextButton(onClick={tools=false;openModule("skills")}){Text(tr("مهارات المشروع المثبتة","Installed project skills"))}
            TextButton(onClick={tools=false;openModule("mcp")}){Text(tr("اتصالات وأدوات MCP","MCP connections and tools"))}
            HorizontalDivider()
            TextButton(enabled=idle&&state.connected&&!state.localOnly&&state.attachment==null&&!state.attachmentLoading&&!state.unresolvedTurn&&state.prompt.isBlank(),onClick={state.prompt="/core ";tools=false}){Text(tr("استعلام Nexus Core","Nexus Core query"))}
            Text(tr("طلب /core يسمح لـ Codex بقراءة بيانات Core المحلية المرتبطة بطلبك، بما فيها الأهداف والأدلة. لا يسمح بتنفيذ المهام.","A /core request allows Codex to read relevant local Core data, including goals and evidence. It does not authorize task execution."),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=idle&&state.connected&&!state.localOnly&&state.attachment==null&&!state.attachmentLoading&&!state.unresolvedTurn&&state.prompt.isBlank(),onClick={state.prompt="/core plan ";tools=false}){Text(tr("تخطيط وتنفيذ Core","Core workflow"))}
            Text(tr("يقترح خطة محلية محددة من خطوة إلى ثلاث خطوات. التنفيذ بعد موافقتك فقط.","Proposes one to three fixed local steps. Execution requires your approval."),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=idle&&state.connected&&!state.localOnly&&state.attachment==null&&!state.attachmentLoading&&!state.unresolvedTurn&&state.prompt.isBlank(),onClick={state.prompt="/core plan orchestrate ";tools=false}){Text(tr("تنسيق مهمة متكاملة","Coordinate a task"))}
            Text(tr("يجمع حالة النظام والأهداف وسجل الخطط ويرسلها إلى Codex للتحليل؛ التنفيذ يحتاج موافقة مستقلة.","Collects system status, goals and workflow receipts for Codex analysis; execution requires separate approval."),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=idle&&state.connected&&state.attachment==null&&!state.attachmentLoading&&!state.unresolvedTurn&&state.prompt.isBlank(),onClick={state.prompt="/core local status";tools=false}){Text(tr("فحص محلي سريع","Fast local status"))}
            TextButton(enabled=idle&&state.connected&&state.attachment==null&&!state.attachmentLoading&&!state.unresolvedTurn&&state.prompt.isBlank(),onClick={state.prompt="/core local performance";tools=false}){Text(tr("قياسات الأداء","Performance metrics"))}
            Text(tr("الأوامر المحلية لا تستدعي النموذج في الطلب الحالي. نتائجها قد تدخل سياق محادثة لاحقة مع Codex؛ لا تستخدم أسراراً.","Local commands do not call the model for this request. Results may enter later Codex chat context; avoid secrets."),style=MaterialTheme.typography.bodySmall)
            val actions=listOf(
                tr("Shrine Live (أضف عقداً أو عقدين)","Shrine Live (append one or two mints)") to "/shrine ",
                tr("مراقبة عملة (أضف العقد)","Observe token (append mint)") to "/observe ",
                tr("محاكاة ورقية (أضف العقد)","Paper mission (append mint)") to "/paper ",
                tr("الأدوات المتاحة","Available tools") to "/tools",
                tr("فحص البيئة","Check environment") to "/check environment",
                tr("التخطيط المتكيف","Adaptive planning") to "/check adaptive",
                tr("مراجعة جلسة تداول","Review paper session") to tr("حلل آخر جلسة تداول ورقي","review my latest paper session"),
                tr("التعلم من الجلسات","Learn from sessions") to tr("تعلم من جلسات التداول الورقي","learn from my paper sessions"),
                "API Anything · MCP" to "/check api",
                tr("قراءة عامة","Public read test") to "/check api public"
            )
            actions.forEach{(label,command)->TextButton(enabled=idle&&state.prompt.isBlank(),onClick={state.prompt=command;tools=false}){Text(label)}}
            if(state.prompt.isNotBlank())Text(tr("أفرغ المسودة أولاً لتجنب استبدالها.","Clear the draft first to avoid overwriting it."),style=MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton(onClick={tools=false}){Text(tr("إغلاق","Close"))}})
    if (history) ChatLibrary(
        sessions = state.sessions, selected = state.selected, arabic = arabic, idle = idle,
        onClose = { history = false },
        onSelect = { id -> if (idle) { if (id != state.selected) state.select(id); history = false } },
        onNew = { if (idle && state.sessions.size < 8) { state.newChat(); history = false } },
        onDelete = { id -> if (idle) deleteId = id }
    )
    deleteId?.let { id ->
        val target = state.sessions.firstOrNull { it.id == id }
        if (target != null) AlertDialog(onDismissRequest = { deleteId = null },
            title = { Text(tr("حذف المحادثة؟", "Delete chat?")) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(target.name.ifBlank { tr("محادثة جديدة", "New chat") }, fontWeight = FontWeight.SemiBold)
                Text(tr("يحذف هذا السجل المحلي فقط. لا يمكن التراجع عن الحذف.", "Only this local transcript is deleted. This cannot be undone."))
            } },
            confirmButton = { TextButton(enabled = idle, onClick = { state.deleteChat(id); deleteId = null }) {
                Text(tr("حذف", "Delete"), color = c.error)
            } },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(tr("إلغاء", "Cancel")) } })
    }
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text(tr("إعدادات النموذج", "Model settings")) },
        text = { LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(state.models) { _, m ->
                Row { RadioButton(state.model == m.id, { state.choose(m) }); TextButton(onClick = { state.choose(m) }) { TechnicalText(m.id) } }
            }
            item {
                HorizontalDivider()
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){
                        Text(tr("التفكير التلقائي","Automatic reasoning"),style=MaterialTheme.typography.titleSmall)
                        Text(tr("اختيار مستوى مدعوم للنموذج المحدد حسب المهمة. لا يغير النموذج أو وضع Fast.","Choose a supported effort for the selected model by task. Model and Fast stay unchanged."),style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked=state.autoReasoning,onCheckedChange={state.updateAutoReasoning(it)})
                }
                val selected=state.models.firstOrNull{it.id==state.model}
                val suggested=ModelRouter.choose(state.autoReasoning,state.localOnly,state.attachment!=null,state.prompt,selected?.efforts.orEmpty(),state.effort,selected?.default.orEmpty())
                if(state.autoReasoning&&state.prompt.isNotBlank())Text(tr("المستوى المقترح للمسودة: ","Draft effort: ")+suggested.effort,style=MaterialTheme.typography.labelMedium)
                Text(if(state.autoReasoning)tr("مستوى التفكير الاحتياطي","Fallback effort")else tr("مستوى التفكير","Reasoning effort"))
            }
            itemsIndexed(state.models.firstOrNull { it.id == state.model }?.efforts.orEmpty()) { _, e ->
                Row { RadioButton(state.effort == e, { state.chooseEffort(e) }); TextButton(onClick = { state.chooseEffort(e) }) { TechnicalText(e) } }
            }
            item {
                Row { Checkbox(state.fast, { state.chooseFast(it) }, enabled = state.models.firstOrNull { it.id == state.model }?.fast == true)
                    Text(tr("Fast — قد يزيد استهلاك الحصة", "Fast — may increase usage")) }
            }
        } },
        confirmButton = { TextButton(onClick = { settings = false }) { Text(tr("تم", "Done")) } })
}

@Composable
private fun TurnCard(user:String,answer:String,arabic:Boolean,streaming:Boolean=false,compact:Boolean=true,trace:List<String> = emptyList(),chart:String?=null,chartOffset:Int=0,copyUser:()->Unit,copy:()->Unit){
    val visible=remember(answer,streaming){ChatPresentation.displayAnswer(answer,streaming)}
    val snapshot=remember(user){ChatPresentation.isGmgnSnapshot(user)}
    val c=MaterialTheme.colorScheme
    var inspectUser by remember(user){mutableStateOf(false)}
    var showTrace by remember(user,answer){mutableStateOf(false)}
    if(inspectUser)AlertDialog(onDismissRequest={inspectUser=false},title={Text(if(arabic)"البيانات الأصلية"else "Original data")},text={
        Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){TechnicalText(user)}
    },confirmButton={TextButton(onClick={inspectUser=false}){Text(if(arabic)"إغلاق"else "Close")}},dismissButton={TextButton(onClick=copyUser){Text(if(arabic)"نسخ"else "Copy")}})
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(if(compact)7.dp else 14.dp)){
        Surface(Modifier.align(Alignment.End).widthIn(max=520.dp).fillMaxWidth(if(compact).84f else .87f).then(if(compact)Modifier.wrapContentWidth(Alignment.End)else Modifier),shape=RoundedCornerShape(if(compact)16.dp else 24.dp),color=c.surfaceVariant){
            Column(Modifier.padding(horizontal=if(compact)11.dp else 16.dp,vertical=if(compact)8.dp else 12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                if(snapshot){
                    Text(if(arabic)"تحليل بيانات GMGN"else "Analyze GMGN snapshot",fontWeight=FontWeight.SemiBold,style=MaterialTheme.typography.bodyLarge)
                    Text("GMGN · "+(ChatPresentation.snapshotAction(user)?:"snapshot"),style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
                    TextButton(onClick={inspectUser=true}){Text(if(arabic)"عرض البيانات"else "View data")}
                }else SelectionContainer{
                    if(compact)Text(user,style=MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=21.sp,textDirection=if(ChatPresentation.isCommand(user))TextDirection.Ltr else TextDirection.ContentOrLtr,fontFamily=if(ChatPresentation.isCommand(user))FontFamily.Monospace else FontFamily.Default))
                    else ConversationText(user)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=if(compact)6.dp else 10.dp),verticalArrangement=Arrangement.spacedBy(if(compact)6.dp else 10.dp)){
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                ModuleIcon("ai", Icons.Outlined.SmartToy, Modifier.size(30.dp))
                Text("Nexus", fontWeight=FontWeight.SemiBold, style=MaterialTheme.typography.titleSmall)
                if (streaming) {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth=1.5.dp)
                    Text(if(arabic)"جارٍ الرد" else "Responding", color=c.onSurfaceVariant, style=MaterialTheme.typography.labelSmall)
                }
            }
            if(chart==null){
                SelectionContainer{
                    NexusAnswerText(visible.ifBlank{if(arabic)"اقتراح مهمة"else "Task proposal"},compact,arabic)
                }
            }else{
                val (before,after)=ChatPresentation.splitAtChart(visible,chartOffset)
                if(before.isNotBlank())key("before-chart"){SelectionContainer{NexusAnswerText(before,compact,arabic)}}
                key("inline-chart"){ChatCandleCard(chart,arabic,compact)}
                if(after.isNotBlank())key("after-chart"){SelectionContainer{NexusAnswerText(after,compact,arabic)}}
            }
            if(!streaming)Row(verticalAlignment=Alignment.CenterVertically){
                IconButton(onClick=copy,enabled=visible.isNotBlank()){Icon(Icons.Outlined.ContentCopy,if(arabic)"نسخ الرد"else "Copy answer",modifier=Modifier.size(19.dp),tint=c.onSurfaceVariant)}
                IconButton(onClick=copyUser){Icon(Icons.Outlined.Description,if(arabic)"نسخ الطلب"else "Copy prompt",modifier=Modifier.size(19.dp),tint=c.onSurfaceVariant)}
                if(trace.isNotEmpty()){
                    val failures=trace.count{!it.startsWith("✓")}
                    TextButton(onClick={showTrace=!showTrace},modifier=Modifier.weight(1f,false),contentPadding=PaddingValues(horizontal=4.dp,vertical=0.dp)){
                        Text((if(arabic)"الأدوات "else "Tools ")+trace.size+(if(failures>0)" · ✗ "+failures else " · ✓"),style=MaterialTheme.typography.labelSmall,color=if(failures>0)c.error else c.onSurfaceVariant,maxLines=1)
                        Icon(Icons.Outlined.KeyboardArrowDown,null,modifier=Modifier.size(14.dp))
                    }
                }
            }
            if(trace.isNotEmpty()&&showTrace)Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),color=c.surfaceVariant.copy(alpha=.55f)){
                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    trace.forEach{entry->Text(entry,style=MaterialTheme.typography.labelSmall.copy(textDirection=TextDirection.Ltr),color=if(entry.startsWith("✓"))c.onSurfaceVariant else c.error)}
                }
            }
        }
    }
}


@Composable
private fun ChatLibrary(sessions: List<ChatSession>, selected: String, arabic: Boolean, idle: Boolean,
                        onClose: () -> Unit, onSelect: (String) -> Unit, onNew: () -> Unit, onDelete: (String) -> Unit) {
    fun tr(a: String, e: String) = if (arabic) a else e
    val c = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    val filtered = remember(sessions, query) {
        val term = query.trim()
        sessions.filter { session -> term.isEmpty() || session.turns.any {
            it.user.contains(term, ignoreCase = true) || it.assistant.contains(term, ignoreCase = true)
        } }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.94f).padding(horizontal=12.dp),
            shape=RoundedCornerShape(26.dp), color=c.surface, border=BorderStroke(1.dp,c.outlineVariant)) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    ModuleIcon("ai", Icons.Outlined.ChatBubbleOutline, Modifier.size(44.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tr("المحادثات", "Conversations"), style=MaterialTheme.typography.headlineSmall, fontWeight=FontWeight.SemiBold)
                        Text(tr("سجل Nexus المحلي", "Local Nexus history"), color=c.onSurfaceVariant, style=MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick=onClose) { Icon(Icons.Outlined.Close,tr("إغلاق","Close")) }
                }
                Button(onClick=onNew, enabled=idle && sessions.size<8, modifier=Modifier.fillMaxWidth().heightIn(min=48.dp), shape=RoundedCornerShape(16.dp)) {
                    Icon(Icons.Outlined.Add,null); Spacer(Modifier.width(8.dp)); Text(tr("محادثة جديدة","New conversation"))
                }
                OutlinedTextField(query,{query=it.take(150)},modifier=Modifier.fillMaxWidth(),singleLine=true,
                    leadingIcon={Icon(Icons.Outlined.Search,null)},placeholder={Text(tr("ابحث في محادثاتك","Search conversations"))},
                    trailingIcon={if(query.isNotEmpty())IconButton(onClick={query=""}){Icon(Icons.Outlined.Close,tr("مسح البحث","Clear search"))}},
                    shape=RoundedCornerShape(16.dp))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(tr("المحادثات المحفوظة","Saved conversations"),style=MaterialTheme.typography.titleSmall,modifier=Modifier.weight(1f))
                    Text("${sessions.size}/8",style=MaterialTheme.typography.labelMedium,color=c.onSurfaceVariant)
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(filtered.isEmpty())item {
                        Text(tr("لا توجد نتائج مطابقة","No matching conversations"),Modifier.padding(12.dp),color=c.onSurfaceVariant)
                    }
                    itemsIndexed(filtered,key={_,session->session.id}) { _, session ->
                        val current = session.id == selected
                        val preview = session.turns.lastOrNull()?.let { it.assistant.ifBlank { it.user } }.orEmpty()
                        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),
                            color=if(current)c.primaryContainer else c.surfaceVariant.copy(alpha=.45f),
                            border=BorderStroke(1.dp,if(current)c.primary else c.outlineVariant)) {
                            Row(Modifier.fillMaxWidth().padding(5.dp),verticalAlignment=Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).clickable(enabled=idle){onSelect(session.id)}.padding(8.dp),
                                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                    Icon(if(current)Icons.Outlined.CheckCircle else Icons.Outlined.ChatBubbleOutline,null,
                                        tint=if(current)c.primary else c.onSurfaceVariant,modifier=Modifier.size(23.dp))
                                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                        Text(session.name.ifBlank{tr("محادثة جديدة","New conversation")},maxLines=1,overflow=TextOverflow.Ellipsis,
                                            style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,
                                            color=if(current)c.onPrimaryContainer else c.onSurface)
                                        if(preview.isNotBlank())Text(preview.replace(Regex("\\s+")," ").take(160),maxLines=2,overflow=TextOverflow.Ellipsis,
                                            style=MaterialTheme.typography.bodySmall,color=if(current)c.onPrimaryContainer else c.onSurfaceVariant)
                                        Text((if(current)tr("الحالية · ","Current · ")else "")+session.turns.size+tr(" تبادلات"," exchanges"),
                                            style=MaterialTheme.typography.labelSmall,color=if(current)c.onPrimaryContainer else c.onSurfaceVariant)
                                    }
                                }
                                IconButton(onClick={onDelete(session.id)},enabled=idle) {
                                    Icon(Icons.Outlined.DeleteOutline,tr("حذف المحادثة","Delete conversation"),tint=c.onSurfaceVariant,modifier=Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color=c.outlineVariant)
                Text(tr("يُحفظ آخر 12 تبادلاً لكل محادثة. الحد 8 محادثات.","Last 12 exchanges per conversation are retained. Limit: 8."),
                    style=MaterialTheme.typography.labelSmall,color=c.onSurfaceVariant)
            }
        }
    }
}
