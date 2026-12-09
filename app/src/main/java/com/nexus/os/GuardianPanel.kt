package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.text.DateFormat
import java.util.Date

private suspend fun guardianRequest(token:String,path:String,body:JSONObject?=null):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765"+path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=5000;c.readTimeout=10000
        c.setRequestProperty("Authorization","Bearer "+token)
        if(body!=null){
            c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
            val bytes=body.toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size);c.outputStream.use{it.write(bytes)}
        }
        check(c.responseCode==200){"Guardian HTTP "+c.responseCode}
        JSONObject(c.inputStream.bufferedReader().use{it.readText()})
    }finally{c.disconnect()}
}

@Composable
internal fun GuardianPanel(state:NexusChatState,arabic:Boolean,open: (String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var confirmResume by remember{mutableStateOf(false)}
    var audit by remember{mutableStateOf(false)}
    val scripts=listOf("python_check" to tr("اختبار Python","Python self-test"),
        "tools_check" to tr("فحص الأدوات","Tool availability"),
        "workspace_check" to tr("اختبار مساحة مؤقتة","Temporary workspace"),
        "api_anything_check" to tr("فحص API Anything MCP","API Anything MCP check"),
        "api_anything_read" to tr("قراءة API عامة · X عند الحاجة","Public API read · on-demand X"),
        "shrine_chat_control" to tr("تحكم Codex برصد Shrine · قراءة فقط","Codex Shrine observation control · read only"),
        "session_research" to tr("بحث الجلسة الورقية · Nexus Core","Paper session research · Nexus Core"),
        "session_learn" to tr("ذاكرة الأبحاث والتعلم","Research memory and learning"),
        "project_syntax_check" to tr("فحص صياغة المشروع","Project syntax check"),
        "project_regression_check" to tr("اختبارات المشروع","Project regression checks"),
        "build_environment_check" to tr("فحص بيئة البناء","Build environment check"))
    fun request(path:String="/guardian",body:JSONObject?=null){
        if(!state.connected||busy)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{data=guardianRequest(token,path,body)}
            catch(e:CancellationException){throw e}
            catch(e:Exception){
                error=tr("لم يتأكد الطلب. أعد قراءة الحالة.","Request not confirmed. Refresh status.")+" "+(e.message?:"")
                data=null
            }
            finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){data=null;error="";if(state.connected)request()}
    val current=data
    val ready=current?.optBoolean("ready")==true
    val paused=current?.optBoolean("paused",true)!=false
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            ModuleHeading("guardian","Nexus Guardian",tr("سياسات الأذونات","Permission policy"),Icons.Outlined.Shield)
            Text(tr("سياسات التشخيص ومرشحات Forge والتخطيط والتعديل والاختبار. لا يعزل Termux أو يتحكم بالتطبيقات الأخرى.",
                "Policy gate for diagnostics, Forge preparation, planning, edits and tests. Not Termux isolation or control of other apps."))
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("اربط الوكيل","Pair agent"))}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            Text(if(!ready)tr("الحالة غير مؤكدة أو التخزين غير متاح","Status unknown or storage unavailable")
                else if(paused)tr("المهام محظورة","Jobs paused")else tr("المهام مسموحة بعد الموافقة","Jobs enabled with approval"),
                style=MaterialTheme.typography.titleMedium)
            Button(enabled=state.connected&&!busy,onClick={
                request("/guardian/pause",JSONObject().put("paused",true))
            },colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=MaterialTheme.colorScheme.onError),
                modifier=Modifier.fillMaxWidth()){Text(tr("إيقاف طارئ للمهام","Emergency pause jobs"))}
            OutlinedButton(enabled=ready&&paused&&!busy,onClick={confirmResume=true},modifier=Modifier.fillMaxWidth()){
                Text(tr("استئناف السماح بالمهام","Resume job permissions"))
            }
            Text(tr("الإيقاف يمنع مهام التشخيص ومرشحات Forge الجديدة ويطلب إلغاء التشخيص النشط. لا يلغي إنشاء مرشح بدأ بالفعل أو طلب نموذج أُرسل، ويمنع حفظ الخطة أثناء الإيقاف.",
                "Pause blocks new diagnostics and Forge preparations, requests active diagnostic cancellation, but does not cancel admitted preparation or a sent model request; blocks plan persistence while paused."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=state.connected&&!busy,onClick={request()},modifier=Modifier.fillMaxWidth()){Text(tr("تحديث الحالة","Refresh status"))}
        }
    }
    AgentPolicyPanel(state,arabic)
    if(current!=null){
        NexusGlassCard(Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(tr("سياسة الأدوات","Tool policy"),style=MaterialTheme.typography.titleMedium)
                Text(tr("تفعيل قراءة API العامة يحفظ تفويض قراءات X العامة داخل المحادثة دون تأكيد لكل طلب. مهام التشخيص الأخرى تبقى بموافقة منفصلة. عطّل الإذن لإيقاف القراءات الجديدة.","Allowing public API reads saves permission for on-demand public X chat reads without per-call confirmation. Other diagnostic jobs still need individual approval. Disable to block new reads."),style=MaterialTheme.typography.bodySmall)
                Text(tr("إذن Shrine يتيح بدء الرصد أو تبديل العملات أو إيقافه من محادثة Codex عند طلبك. إلغاء الإذن يوقف جلسة Codex النشطة. لا يسمح بالتداول.", "Shrine permission allows Codex to start, switch or stop observation on request. Revoking it ends active Codex-owned observation. No trading."),style=MaterialTheme.typography.bodySmall)
                val allowed=current.optJSONObject("allowed")
                scripts.forEach{(id,title)->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(title,Modifier.weight(1f))
                        Switch(checked=allowed?.optBoolean(id)==true,enabled=ready&&!busy,onCheckedChange={enabled->
                            request("/guardian/rule",JSONObject().put("script",id).put("enabled",enabled))
                        })
                    }
                }
                HorizontalDivider()
                Text(tr("الملفات الخارجية، الأوامر الحرة، المهارات المستوردة: غير مفعلة عبر الوكيل.","External files, arbitrary commands, imported skills: not enabled through agent."))
            }
        }
        NexusGlassCard(Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text(tr("سجل التدقيق","Audit log"),style=MaterialTheme.typography.titleMedium)
                TextButton(onClick={audit=!audit}){Text(if(audit)tr("إخفاء","Hide")else tr("آخر 30 حدثاً","Last 30 events"))}
                if(audit){
                    val rows=current.optJSONArray("audit")
                    for(i in 0 until minOf(rows?.length()?:0,30)){
                        val row=rows!!.getJSONObject(i)
                        HorizontalDivider()
                        TechnicalText(row.optString("event")+" · "+row.optString("source"))
                        if(row.optString("script").isNotEmpty())TechnicalText(row.optString("script"))
                        Text(DateFormat.getDateTimeInstance().format(Date(row.optLong("time")*1000)),style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    if(confirmResume)AlertDialog(onDismissRequest={confirmResume=false},title={Text(tr("استئناف السماح؟","Resume permissions?"))},
        text={Text(tr("لا يتم تشغيل أي مهمة تلقائياً؛ ستحتاج موافقة جديدة.","No automatic task restart; fresh approval required."))},
        confirmButton={TextButton(onClick={confirmResume=false;request("/guardian/pause",JSONObject().put("paused",false))}){Text(tr("استئناف","Resume"))}},
        dismissButton={TextButton(onClick={confirmResume=false}){Text(tr("إلغاء","Cancel"))}})
}
