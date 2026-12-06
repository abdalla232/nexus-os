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
import androidx.compose.ui.Alignment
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
            check(script in setOf("python_check","tools_check","workspace_check","api_anything_check","api_anything_read"))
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
    var inspect by remember(jobId){mutableStateOf(false)}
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
            "api_anything_check"->tr("اختبار API Anything MCP","API Anything MCP check")
            "api_anything_read"->tr("قراءة Hacker News العامة","Hacker News public read")
            else->tr("اختبار مجلد مؤقت","Temporary workspace test")
        }
        Card(Modifier.fillMaxWidth()){
            Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(tr("اقتراح مهمة · لم تُنفذ","Proposed action · not executed"),style=MaterialTheme.typography.labelMedium)
                Text(title,style=MaterialTheme.typography.titleMedium)
                TechnicalText(remaining.toString()+" s",style=MaterialTheme.typography.labelSmall)
                Text(when(proposal.script){
                    "workspace_check"->tr("كتابة وقراءة ملف مؤقت فقط","Write and read a disposable file only")
                    "api_anything_read"->tr("طلب HTTPS عام إلى Hacker News، دون حساب أو متصفح.","Public HTTPS request to Hacker News, no account or browser.")
                    "api_anything_check"->tr("تشغيل MCP وقراءة الفهرس المحلي فقط.","Start MCP and read the local catalog only.")
                    else->tr("فحص تشخيصي للقراءة","Read-only diagnostic")
                },style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    Button(enabled=!state.agentBusy&&remaining>0,onClick={decide(proposal,true)}){Text(tr("موافقة وتشغيل","Approve & run"))}
                    TextButton(enabled=!state.agentBusy,onClick={decide(proposal,false)}){Text(tr("رفض","Reject"))}
                    // Countdown is shown separately to preserve touch target widths.
                }
            }
        }
    }
    if(jobId!=null){
        val status=detail?.optString("status").orEmpty()
        val task=when(detail?.optString("script")){
            "python_check"->tr("اختبار Python","Python self-test")
            "tools_check"->tr("فحص توفر الأدوات","Tool availability")
            "workspace_check"->tr("اختبار مجلد مؤقت","Temporary workspace test")
            "api_anything_check"->tr("اختبار API Anything MCP","API Anything MCP check")
            "api_anything_read"->tr("قراءة Hacker News العامة","Hacker News public read")
            else->tr("مهمة تشخيصية","Diagnostic job")
        }
        val label=when(status){
            "COMPLETED"->tr("اكتمل التنفيذ","Completed")
            "FAILED"->tr("فشل التنفيذ","Failed")
            "TIMEOUT"->tr("انتهت المهلة","Timed out")
            "STOPPED"->tr("تم الإيقاف","Stopped")
            "INTERRUPTED"->tr("انقطع التنفيذ","Interrupted")
            "QUEUED"->tr("بانتظار التنفيذ","Queued")
            "RUNNING"->tr("قيد التنفيذ","Running")
            "STOPPING"->tr("جارٍ الإيقاف","Stopping")
            else->tr("بانتظار النتيجة","Awaiting result")
        }
        Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(
            containerColor=if(status=="COMPLETED") MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceVariant)){
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(tr("نتيجة التنفيذ الفعلية","Actual job result"),style=MaterialTheme.typography.labelMedium)
                Text(task,style=MaterialTheme.typography.titleMedium)
                Text(label,style=MaterialTheme.typography.bodyMedium)
                if(status.isNotEmpty())TechnicalText(status+" · "+(detail?.optLong("elapsed_ms")?:0L)+" ms")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically){
                    TextButton(enabled=detail!=null,onClick={inspect=true}){Text(tr("التفاصيل","Details"))}
                    TextButton(onClick={state.agentJob=null}){Text(tr("إخفاء","Hide"))}
                }
            }
        }
    }
    if(inspect&&detail!=null){
        val row=detail!!
        AlertDialog(onDismissRequest={inspect=false},title={Text(tr("نتيجة الأداة","Tool result"))},
            text={Column(Modifier.heightIn(max=440.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                TechnicalText(row.optString("status")+" · "+row.optLong("elapsed_ms")+" ms")
                NexusJobResult(row.optString("log").take(4096),arabic)
            }},confirmButton={TextButton(onClick={inspect=false}){Text(tr("إغلاق","Close"))}})
    }
}


@Composable internal fun NexusJobResult(log:String,arabic:Boolean){
    fun tr(a:String,e:String)=if(arabic)a else e
    val parsed=remember(log){runCatching{JSONObject(log)}.getOrNull()}
    var raw by remember(log){mutableStateOf(false)}
    if(parsed?.optString("provider")=="api-anything"){
        val result=parsed.optJSONObject("result")
        Text("API Anything"+parsed.optString("version").takeIf{it.isNotBlank()}?.let{" · "+it}.orEmpty(),
            style=MaterialTheme.typography.titleLarge)
        if(parsed.optBoolean("mcp_initialized")){
            Text(tr("تمت تهيئة MCP","MCP initialized"),color=MaterialTheme.colorScheme.tertiary,style=MaterialTheme.typography.labelMedium)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Column(Modifier.weight(1f)){
                Text(tr("أدوات MCP المكتشفة","Discovered MCP tools"),style=MaterialTheme.typography.labelSmall)
                Text(if(parsed.has("upstream_tools_count"))parsed.optInt("upstream_tools_count").toString() else "—",
                    style=MaterialTheme.typography.headlineSmall)
            }
            Column(Modifier.weight(1f)){
                Text(tr("النتائج المستخرجة","Extracted records"),style=MaterialTheme.typography.labelSmall)
                val count=when{
                    result?.has("observed_count")==true->result.optInt("observed_count").toString()
                    result?.has("site_count")==true->result.optInt("site_count").toString()
                    else->"—"
                }
                Text(count,style=MaterialTheme.typography.headlineSmall)
            }
        }
        result?.let{data->
            if(data.has("site")) Text(data.optString("site")+" / "+data.optString("operation"),style=MaterialTheme.typography.titleMedium)
            if(data.optInt("tier")==1)Text("HTTP · Tier 1",style=MaterialTheme.typography.labelMedium)
            val samples=data.optJSONArray("sample_titles")?:data.optJSONArray("sample_sites")
            if(samples!=null){
                Text(tr("عينة من النتائج","Result preview"),style=MaterialTheme.typography.titleMedium)
                for(i in 0 until minOf(samples.length(),15)){
                    HorizontalDivider()
                    ConversationText(samples.optString(i),style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if(parsed.has("reason"))Text(parsed.optString("reason"),color=MaterialTheme.colorScheme.error)
        TextButton(onClick={raw=!raw}){Text(if(raw)tr("إخفاء JSON","Hide JSON")else tr("عرض JSON الأصلي","View original JSON"))}
        if(raw)TechnicalText(log)
    }else if(log.isNotBlank())TechnicalText(log)
}
