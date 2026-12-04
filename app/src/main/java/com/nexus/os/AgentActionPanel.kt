package com.nexus.os

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.UUID

internal data class AgentProposal(val ticket:String,val session:String,val request:String,val script:String,val expires:Long) {
    companion object {
        fun parse(e:JSONObject, session:String, request:String):AgentProposal? = runCatching {
            val ticket=e.getString("ticket")
            check(UUID.fromString(ticket).toString()==ticket)
            check(e.getString("session")==session && e.getString("request")==request)
            val script=e.getString("script")
            check(script in setOf("python_check","tools_check","workspace_check"))
            val ttl=e.getInt("expires_in")
            check(ttl in 1..300)
            AgentProposal(ticket,session,request,script,SystemClock.elapsedRealtime()+ttl*1000L)
        }.getOrNull()
    }
}

private suspend fun agentRequest(token:String,path:String,body:JSONObject?=null):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765"+path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=5000;c.readTimeout=10000
        c.setRequestProperty("Authorization","Bearer "+token)
        if(body!=null){
            c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
            val bytes=body.toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size);c.outputStream.use{it.write(bytes)}
        }
        check(c.responseCode==200){"Bridge HTTP "+c.responseCode}
        JSONObject(c.inputStream.bufferedReader().use{it.readText()})
    }finally{c.disconnect()}
}

@Composable
internal fun AgentActionPanel(state:NexusChatState,arabic:Boolean,scope:CoroutineScope){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val proposal=state.proposal
    val jobId=state.agentJob
    var detail by remember(jobId){mutableStateOf<JSONObject?>(null)}
    var inspect by remember{mutableStateOf(false)}
    var remaining by remember(proposal){mutableStateOf(300L)}
    LaunchedEffect(proposal){
        if(proposal==null)return@LaunchedEffect
        while(isActive){
            remaining=((proposal.expires-SystemClock.elapsedRealtime())/1000).coerceAtLeast(0)
            if(remaining==0L){if(state.proposal==proposal)state.proposal=null;break}
            delay(1000)
        }
    }
    LaunchedEffect(jobId,state.token){
        if(jobId==null)return@LaunchedEffect
        val token=state.token
        while(isActive){
            try{
                val a=agentRequest(token,"/jobs").getJSONArray("jobs")
                val row=(0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.optString("id")==jobId}
                detail=row
                if(row!=null && row.optString("status") !in setOf("QUEUED","RUNNING","STOPPING"))break
                delay(1000)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){delay(3000)}
        }
    }
    fun decide(p:AgentProposal, approved:Boolean){
        if(state.agentBusy||state.busy||state.proposal!=p||SystemClock.elapsedRealtime()>=p.expires)return
        val token=state.token
        state.proposal=null;state.agentBusy=true;state.error=""
        scope.launch{
            try{
                val r=agentRequest(token,"/agent/decide",JSONObject()
                    .put("ticket",p.ticket).put("session",p.session).put("request",p.request).put("approved",approved))
                if(approved)state.agentJob=r.getJSONObject("job").getString("id")
            }catch(e:CancellationException){throw e}
            catch(e:Exception){state.error=tr("لم يصل تأكيد القرار. تحقق من Jobs قبل إعادة الطلب. ","Decision not confirmed. Check Jobs before requesting again. ")+(e.message?:"")}
            finally{state.agentBusy=false}
        }
    }
    if(state.agentBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
    if(proposal!=null&&!state.busy){
        val title=when(proposal.script){
            "python_check"->tr("اختبار Python","Python self-test")
            "tools_check"->tr("فحص توفر الأدوات","Tool availability")
            else->tr("اختبار مجلد مؤقت","Temporary workspace test")
        }
        Card(Modifier.fillMaxWidth()){
            Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(tr("اقتراح مهمة · لم تُنفذ","Proposed action · not executed"),style=MaterialTheme.typography.labelMedium)
                Text(title,style=MaterialTheme.typography.titleSmall)
                Text(if(proposal.script=="workspace_check")tr("كتابة وقراءة ملف مؤقت فقط","Write and read a disposable file only")else tr("فحص تشخيصي للقراءة","Read-only diagnostic"),style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Button(enabled=!state.agentBusy&&remaining>0,onClick={decide(proposal,true)}){Text(tr("موافقة وتشغيل","Approve & run"))}
                    TextButton(enabled=!state.agentBusy,onClick={decide(proposal,false)}){Text(tr("رفض","Reject"))}
                    Text(remaining.toString()+"s",style=MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if(jobId!=null){
        val status=detail?.optString("status")?:tr("بانتظار النتيجة","Awaiting result")
        Card(Modifier.fillMaxWidth()){
            Row(Modifier.padding(8.dp).fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Column(Modifier.weight(1f)){
                    Text(tr("نتيجة التنفيذ الفعلية","Actual job result"),style=MaterialTheme.typography.labelMedium)
                    Text(status,style=MaterialTheme.typography.titleSmall)
                }
                TextButton(enabled=detail!=null,onClick={inspect=true}){Text(tr("النتيجة","Result"))}
                TextButton(onClick={state.agentJob=null}){Text(tr("إخفاء","Hide"))}
            }
        }
    }
    if(inspect&&detail!=null)AlertDialog(onDismissRequest={inspect=false},title={Text(tr("سجل المهمة","Job log"))},
        text={Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){
            Text(detail!!.optString("status")+" · "+detail!!.optLong("elapsed_ms")+" ms")
            Text(detail!!.optString("log").take(4096),fontFamily=FontFamily.Monospace)
        }},confirmButton={TextButton(onClick={inspect=false}){Text(tr("إغلاق","Close"))}})
}
