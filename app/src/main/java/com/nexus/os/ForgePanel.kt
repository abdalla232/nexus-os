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
import java.io.ByteArrayOutputStream
import java.util.UUID

private suspend fun forgeInventory(token:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/forge/dashboard").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=5000
        c.setRequestProperty("Authorization","Bearer "+token)
        check(c.responseCode==200){"Forge HTTP "+c.responseCode}
        val out=ByteArrayOutputStream()
        c.inputStream.use{input->
            val buf=ByteArray(4096)
            while(true){
                val n=input.read(buf);if(n<0)break
                check(out.size()+n<=65536){"Dashboard too large"}
                out.write(buf,0,n)
            }
        }
        JSONObject(out.toString("UTF-8")).also{
            check(it.getInt("schema")==1 && it.getString("mode")=="recorded-read-only")
            for(key in listOf("candidates","releases","snapshots"))check(it.getJSONArray(key).length()<=12)
        }
    }finally{c.disconnect()}
}
private suspend fun forgePrepare(token:String,request:String,task:String,scope:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/forge/prepare").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=240000
        c.requestMethod="POST";c.doOutput=true
        c.setRequestProperty("Authorization","Bearer "+token)
        c.setRequestProperty("Content-Type","application/json")
        val bytes=JSONObject().put("request",request).put("task",task).put("scope",scope)
            .put("approved",true).toString().toByteArray(Charsets.UTF_8)
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use{it.write(bytes)}
        val code=c.responseCode
        val stream=if(code==200)c.inputStream else c.errorStream
        val out=ByteArrayOutputStream()
        stream?.use{input->
            val buf=ByteArray(1024)
            while(true){
                val n=input.read(buf);if(n<0)break
                check(out.size()+n<=8192){"Response too large"}
                out.write(buf,0,n)
            }
        }
        val body=JSONObject(out.toString("UTF-8"))
        check(code==200){"Forge HTTP "+code+" · "+body.optString("error").take(160)}
        check(body.getString("status")=="PREPARED" && Regex("[0-9a-f]{12}").matches(body.getString("id")))
        body
    }finally{c.disconnect()}
}
@Composable
private fun ForgeStage(label:String,status:String,arabic:Boolean){
    val color=when(status){
        "KOTLIN_TESTED","APK_BUILT_SIGNATURE_VERIFIED","APK_SNAPSHOT_VERIFIED","PLAN_READY","DOCUMENT_APPLIED"->MaterialTheme.colorScheme.primary
        "OUT_OF_SCOPE","PREPARE_FAILED","COMPILE_FAILED","CONTRACT_FAILED","BUILD_OR_VERIFICATION_FAILED","SNAPSHOT_FAILED","EVIDENCE_MISMATCH"->MaterialTheme.colorScheme.error
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
        if(status=="NOT_RECORDED")Text(if(arabic)"غير مسجّل" else "Not recorded",color=color,style=MaterialTheme.typography.labelSmall)
        else Surface(Modifier.weight(1.4f),shape=MaterialTheme.shapes.small,color=color.copy(alpha=.10f)){Text(status,Modifier.padding(6.dp),color=color,style=MaterialTheme.typography.labelSmall.copy(textDirection=androidx.compose.ui.text.style.TextDirection.Ltr))}
    }
}
@Composable
internal fun ForgePanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    var result by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    var selected by remember{mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    var create by remember{mutableStateOf(false)}
    var approve by remember{mutableStateOf(false)}
    var task by remember{mutableStateOf("")}
    var kind by remember{mutableStateOf("docs")}
    var sending by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")}
    var createError by remember{mutableStateOf("")}
    if(create)AlertDialog(onDismissRequest={create=false},
        title={Text(tr("مهمة تطوير جديدة","New development task"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(task,{task=it.take(500)},modifier=Modifier.fillMaxWidth(),
                label={Text(tr("وصف المهمة","Task description"))},minLines=2,maxLines=4)
            Text(tr("النطاق المسموح","Allowed scope"))
            Row{RadioButton(kind=="docs",{kind="docs"});Text(tr("وثائق التطوير","Development notes"),Modifier.padding(top=12.dp))}
            Row{RadioButton(kind=="chat-ui",{kind="chat-ui"});Text(tr("تنسيق المحادثة","Chat presentation"),Modifier.padding(top=12.dp))}
            Text(tr("لا تُدخل رموزاً سرية. ينشئ نسخة Git محلية فقط.","Do not enter secrets. Creates a local Git candidate only."),style=MaterialTheme.typography.bodySmall)
        }},
        confirmButton={TextButton(enabled=task.isNotBlank(),onClick={create=false;approve=true}){Text(tr("مراجعة الطلب","Review request"))}},
        dismissButton={TextButton(onClick={create=false}){Text(tr("إلغاء","Cancel"))}})
    if(approve)AlertDialog(onDismissRequest={approve=false},
        title={Text(tr("الموافقة على إنشاء المرشح؟","Approve candidate preparation?"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(task);TechnicalText(kind)
            Text(tr("ينسخ مستودع Nexus المحلي فقط. لا تشغيل Codex أو تعديل الكود أو بناء APK.","Copies only the local Nexus repository. No Codex, code edits or APK build."))
        }},
        confirmButton={TextButton(enabled=state.connected&&!state.busy&&!state.agentBusy&&!sending,onClick={
            approve=false;sending=true;notice="";createError=""
            val token=state.token;val request=UUID.randomUUID().toString();val text=task.trim();val selectedScope=kind
            scope.launch{
                try{
                    val response=forgePrepare(token,request,text,selectedScope)
                    selected=response.getString("id")
                    notice=tr("تم إنشاء المرشح: ","Candidate prepared: ")+selected
                    task="";refresh++
                }catch(e:CancellationException){throw e}
                catch(e:Exception){createError=(e.message?:"Forge unavailable")+" · "+tr("حدّث السجل قبل إعادة الطلب.","Refresh before retrying.")}
                finally{sending=false}
            }
        }){Text(tr("إنشاء المرشح","Prepare candidate"))}},
        dismissButton={TextButton(onClick={approve=false}){Text(tr("إلغاء","Cancel"))}})
    LaunchedEffect(state.connected,state.token,refresh){
        result=null;error=""
        if(!state.connected)return@LaunchedEffect
        try{result=forgeInventory(state.token)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Forge unavailable"}
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("Nexus Forge",style=MaterialTheme.typography.headlineSmall)
            Text(tr("مركز التطوير · V0.15.4","Development dashboard · V0.15.4"))
            Text(tr("يعرض الأدلة المسجّلة ويتيح إنشاء مرشح بعد الموافقة. التخطيط والتعديل والاختبار المحدود بعد الموافقة؛ البناء يدوي.",
                "Displays recorded evidence and permits approved candidate preparation. Approved planning, scoped edits and tests; build remains manual."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            else OutlinedButton(onClick={refresh++},modifier=Modifier.fillMaxWidth()){Text(tr("تحديث السجل","Refresh dashboard"))}
            if(state.connected)Button(onClick={create=true},enabled=!sending&&!state.busy&&!state.agentBusy&&result!=null,modifier=Modifier.fillMaxWidth()){
                Text(tr("مهمة تطوير جديدة","New development task"))
            }
            if(sending)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
            if(createError.isNotBlank())Text(createError,color=MaterialTheme.colorScheme.error)
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(state.connected&&result==null&&error.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
            result?.let{r->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    for((key,label) in listOf("candidates" to tr("مرشحات","Candidates"),"releases" to tr("بناء","Builds"),"snapshots" to tr("استعادة","Recovery"))){
                        Surface(Modifier.weight(1f),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceVariant){
                            Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                Text(r.getJSONArray(key).length().toString(),style=MaterialTheme.typography.headlineSmall,color=MaterialTheme.colorScheme.primary)
                                Text(label,style=MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if(r.optBoolean("truncated")||r.optInt("invalid_records")>0)
                    Text(tr("السجل جزئي أو يحتوي سجلات غير صالحة.","Partial history or invalid records."),color=MaterialTheme.colorScheme.error)
            }
        }
    }
    result?.let{r->
        val candidates=r.getJSONArray("candidates")
        val releases=r.getJSONArray("releases")
        val snapshots=r.getJSONArray("snapshots")
        Text(tr("المرشحات","Candidates"),style=MaterialTheme.typography.titleLarge)
        if(candidates.length()==0)Text(tr("لا يوجد مرشح مسجّل","No recorded candidates"))
        for(i in 0 until candidates.length()){
            val row=candidates.getJSONObject(i);val id=row.getString("id")
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    TechnicalText(id+" · "+row.getString("scope"),style=MaterialTheme.typography.titleSmall)
                    ForgeStage(tr("المراجعة","Review"),row.getString("status"),arabic)
                    OutlinedButton(onClick={selected=if(selected==id)null else id},modifier=Modifier.fillMaxWidth()){
                        Text(if(selected==id)tr("إخفاء التفاصيل","Hide details") else tr("عرض مراحل التطوير","Show pipeline"))
                    }
                    if(selected==id){
                        TechnicalText("Base: "+row.getString("base"))
                        ForgeStage(tr("التخطيط","Planning"),row.getString("plan"),arabic)
                        ForgePlannerPanel(state,arabic,id,row.getString("status"),row.getString("plan")) { refresh++ }
                        if(row.getString("developer")=="NOT_RECORDED") ForgeDeveloperPanel(state,arabic,id,row.getString("scope"),row.getString("status"),row.getString("plan")) { refresh++ }
                        ForgeStage(tr("تطبيق الكود","Code applied"),row.getString("developer"),arabic)
                        ForgeStage(tr("الاختبار","Test"),row.getString("test"),arabic)
                        if(row.getString("developer")=="CODE_APPLIED_UNTESTED" && row.getString("status")=="REVIEW_REQUIRED") ForgeTesterPanel(state,arabic,id) { refresh++ }
                        if(!row.isNull("test_ms"))TechnicalText("Test: "+row.getLong("test_ms")+" ms")
                        if(!row.isNull("source_digest"))TechnicalText("Source SHA256: "+row.getString("source_digest")+"…")
                        for(j in 0 until releases.length()){
                            val rel=releases.getJSONObject(j)
                            if(rel.getString("candidate")!=id)continue
                            HorizontalDivider()
                            TechnicalText(rel.getString("id"))
                            ForgeStage(tr("البناء","Build"),rel.getString("status"),arabic)
                            if(!rel.isNull("build_ms"))TechnicalText("Build: "+rel.getLong("build_ms")+" ms")
                            if(!rel.isNull("apk_digest"))TechnicalText("APK SHA256: "+rel.getString("apk_digest")+"…")
                            for(k in 0 until snapshots.length()){
                                val snap=snapshots.getJSONObject(k)
                                if(snap.getString("release")!=rel.getString("id"))continue
                                ForgeStage(tr("حفظ APK","APK snapshot"),snap.getString("status"),arabic)
                                Text(tr("استعادة APK الفعلية غير مختبرة.","APK rollback not tested."),style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        Text(tr("سجل الإصدارات","Release history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until releases.length()){
            val row=releases.getJSONObject(i)
            Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                TechnicalText(row.getString("id"));ForgeStage(tr("البناء","Build"),row.getString("status"),arabic)
                if(!row.isNull("build_ms"))TechnicalText("Build: "+row.getLong("build_ms")+" ms")
            }}
        }
        Text(tr("سجل الاستعادة","Recovery history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until snapshots.length()){
            val row=snapshots.getJSONObject(i)
            Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                TechnicalText(row.getString("id"));ForgeStage(tr("حفظ APK","APK snapshot"),row.getString("status"),arabic)
            }}
        }
    }
}
