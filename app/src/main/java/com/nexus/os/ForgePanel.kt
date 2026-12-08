package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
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
private suspend fun forgePrepare(token:String,request:String,task:String,scope:String,title:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/forge/prepare").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=240000
        c.requestMethod="POST";c.doOutput=true
        c.setRequestProperty("Authorization","Bearer "+token)
        c.setRequestProperty("Content-Type","application/json")
        val bytes=JSONObject().put("request",request).put("task",task).put("scope",scope)
            .put("title",title).put("approved",true).toString().toByteArray(Charsets.UTF_8)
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
private fun forgeStatus(status:String,arabic:Boolean):String {
    val labels=when(status){
        "PREPARED"->"جاهزة للتخطيط" to "Ready to plan"
        "PREPARING"->"قيد التجهيز" to "Preparing"
        "NO_CHANGES"->"لا تغييرات" to "No changes"
        "REVIEW_REQUIRED"->"تحتاج مراجعة" to "Review required"
        "PLAN_READY"->"الخطة جاهزة" to "Plan ready"
        "DOCUMENT_APPLIED"->"المسودة محفوظة" to "Draft saved"
        "CODE_APPLIED_UNTESTED"->"التعديل مطبّق" to "Edit applied"
        "KOTLIN_TESTED"->"نجح الاختبار 23/23" to "Tests passed 23/23"
        "APK_BUILT_SIGNATURE_VERIFIED"->"البناء والتوقيع ناجحان" to "APK verified"
        "APK_BUILT_VERIFICATION_PENDING"->"بانتظار التحقق" to "Verification pending"
        "APK_SNAPSHOT_VERIFIED"->"نسخة APK محفوظة" to "APK saved"
        "BUILDING"->"قيد البناء" to "Building"
        "SNAPSHOT_IN_PROGRESS"->"قيد الحفظ" to "Saving"
        "OUT_OF_SCOPE"->"خارج النطاق" to "Out of scope"
        "PREPARE_FAILED"->"فشل التجهيز" to "Preparation failed"
        "COMPILE_FAILED"->"فشل التجميع" to "Compilation failed"
        "CONTRACT_FAILED"->"فشل الاختبار" to "Contract failed"
        "BUILD_OR_VERIFICATION_FAILED"->"فشل البناء أو التحقق" to "Build or verification failed"
        "SNAPSHOT_FAILED"->"فشل الحفظ" to "Snapshot failed"
        "EVIDENCE_MISMATCH"->"أدلة غير متطابقة" to "Evidence mismatch"
        else->"غير مسجّل" to "Not recorded"
    }
    return if(arabic)labels.first else labels.second
}
private val goodStages=setOf("PLAN_READY","DOCUMENT_APPLIED","CODE_APPLIED_UNTESTED","KOTLIN_TESTED","APK_BUILT_SIGNATURE_VERIFIED","APK_SNAPSHOT_VERIFIED")
private val badStages=setOf("OUT_OF_SCOPE","PREPARE_FAILED","COMPILE_FAILED","CONTRACT_FAILED","BUILD_OR_VERIFICATION_FAILED","SNAPSHOT_FAILED","EVIDENCE_MISMATCH")
@Composable
private fun ForgeStage(label:String,status:String,arabic:Boolean){
    val color=when(status){in goodStages->MaterialTheme.colorScheme.primary;in badStages->MaterialTheme.colorScheme.error;else->MaterialTheme.colorScheme.onSurfaceVariant}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
        Icon(when(status){in goodStages->Icons.Outlined.CheckCircle;in badStages->Icons.Outlined.ErrorOutline;else->Icons.Outlined.Schedule},null,tint=color,modifier=Modifier.size(18.dp))
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
        Surface(shape=MaterialTheme.shapes.small,color=color.copy(alpha=.10f)){
            Text(forgeStatus(status,arabic),Modifier.padding(horizontal=8.dp,vertical=5.dp),color=color,style=MaterialTheme.typography.labelSmall)
        }
    }
}
private fun taskTitle(row:JSONObject,arabic:Boolean):String =
    if(row.isNull("title")||row.optString("title").isBlank())if(arabic)"مهمة تطوير بدون عنوان" else "Untitled development task"
    else row.optString("title").take(160)
@Composable
private fun TaskProgress(row:JSONObject,arabic:Boolean,expanded:Boolean){
    val p=row.optJSONObject("progress")
    if(p==null){
        Text(if(arabic)"حدّث محرك الربط لعرض التقدم" else "Update bridge for progress",style=MaterialTheme.typography.labelSmall)
        return
    }
    val total=p.optInt("total",0)
    val steps=p.optJSONArray("steps")
    if(total !in listOf(3,6)||steps==null||steps.length()!=total)return
    val done=(0 until total).count{steps.optBoolean(it)}
    val labels=if(total==3) {
        if(arabic) listOf("التجهيز","التخطيط","حفظ المسودة") else listOf("Prepare","Plan","Draft")
    } else {
        if(arabic) listOf("التجهيز","التخطيط","التعديل","الاختبار","البناء","التوقيع") else listOf("Prepare","Plan","Edit","Test","Build","Verify")
    }
    val next=(0 until total).firstOrNull{!steps.optBoolean(it)}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
        Text(if(next!=null) (if(arabic)"التالي: " else "Next: ")+labels[next] else (if(arabic)"المراحل المسجّلة مكتملة" else "Recorded milestones complete"),style=MaterialTheme.typography.labelSmall,modifier=Modifier.weight(1f))
        TechnicalText("$done / $total",modifier=Modifier.width(58.dp),style=MaterialTheme.typography.labelSmall)
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)){
        for(i in 0 until total){
            Surface(Modifier.weight(1f).height(5.dp),shape=MaterialTheme.shapes.small,
                color=if(steps.optBoolean(i))MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant){}
        }
    }
    if(expanded)Text(if(arabic)"التقدم حسب السجل، وليس جاهزية التثبيت." else "Recorded milestones, not installation readiness.",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable
internal fun ForgeEvidenceDialog(state: NexusChatState, arabic: Boolean, onDismiss: () -> Unit, openForge: () -> Unit) {
    fun tr(ar: String, en: String) = if (arabic) ar else en
    var result by remember(state.token) { mutableStateOf<JSONObject?>(null) }
    var failed by remember(state.token) { mutableStateOf(false) }
    LaunchedEffect(state.connected, state.token) {
        result = null
        failed = false
        if (!state.connected) return@LaunchedEffect
        try {
            result = forgeInventory(state.token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("سجل مرشحي Forge", "Forge candidate records")) }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val candidates = result?.optJSONArray("candidates")
            when {
                !state.connected -> NexusStatus(tr("جسر Termux غير متصل", "Termux bridge disconnected"), error = true)
                failed -> NexusStatus(tr("تعذر تحميل سجل Forge", "Could not load Forge records"), error = true)
                candidates == null -> NexusStatus(tr("جارٍ جلب نتائج Forge", "Loading Forge records"), loading = true)
                candidates.length() == 0 -> NexusStatus(tr("لا يوجد مرشح مسجّل", "No recorded candidates"))
                else -> for (i in 0 until candidates.length()) {
                    val row = candidates.optJSONObject(i) ?: continue
                    if (i > 0) HorizontalDivider()
                    Text(taskTitle(row, arabic), style = MaterialTheme.typography.titleSmall)
                    TaskProgress(row, arabic, expanded = false)
                    ForgeStage(tr("الاختبار", "Test"), row.optString("test"), arabic)
                    val file = row.optJSONArray("changed_files")?.optString(0)?.takeIf { it.isNotBlank() }
                    if (file != null) {
                        Text(tr("الملف المعدّل", "Changed file"), style = MaterialTheme.typography.labelMedium)
                        TechnicalText(file)
                    } else {
                        Text(tr("لا يوجد ملف معدّل مسجّل", "No changed file recorded"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = openForge) { Text(tr("فتح Forge", "Open Forge")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) } })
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
    var taskName by remember{mutableStateOf("")}
    var showTechnical by remember{mutableStateOf(false)}
    var history by remember{mutableStateOf(false)}
    var kind by remember{mutableStateOf("docs")}
    var sending by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")}
    var createError by remember{mutableStateOf("")}
    if(create)AlertDialog(onDismissRequest={create=false},
        title={Text(tr("مهمة تطوير جديدة","New development task"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(taskName,{taskName=it.filter{c->!c.isISOControl()}.take(80)},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(tr("اسم المهمة","Task name"))})
            OutlinedTextField(task,{task=it.take(500)},modifier=Modifier.fillMaxWidth(),
                label={Text(tr("وصف المهمة","Task description"))},minLines=2,maxLines=4)
            Text(tr("النطاق المسموح","Allowed scope"))
            Row{RadioButton(kind=="docs",{kind="docs"});Text(tr("وثائق التطوير","Development notes"),Modifier.padding(top=12.dp))}
            Row{RadioButton(kind=="chat-ui",{kind="chat-ui"});Text(tr("تنسيق المحادثة","Chat presentation"),Modifier.padding(top=12.dp))}
            Text(tr("لا تُدخل رموزاً سرية. ينشئ نسخة Git محلية فقط.","Do not enter secrets. Creates a local Git candidate only."),style=MaterialTheme.typography.bodySmall)
        }},
        confirmButton={TextButton(enabled=task.isNotBlank()&&taskName.isNotBlank(),onClick={create=false;approve=true}){Text(tr("مراجعة الطلب","Review request"))}},
        dismissButton={TextButton(onClick={create=false}){Text(tr("إلغاء","Cancel"))}})
    if(approve)AlertDialog(onDismissRequest={approve=false},
        title={Text(tr("الموافقة على إنشاء المرشح؟","Approve candidate preparation?"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(taskName,style=MaterialTheme.typography.titleMedium);Text(task);TechnicalText(kind)
            Text(tr("ينسخ مستودع Nexus المحلي فقط. لا تشغيل Codex أو تعديل الكود أو بناء APK.","Copies only the local Nexus repository. No Codex, code edits or APK build."))
        }},
        confirmButton={TextButton(enabled=state.connected&&!state.busy&&!state.agentBusy&&!sending,onClick={
            approve=false;sending=true;notice="";createError=""
            val token=state.token;val request=UUID.randomUUID().toString();val text=task.trim();val selectedScope=kind;val name=taskName.trim()
            scope.launch{
                try{
                    val response=forgePrepare(token,request,text,selectedScope,name)
                    check(response.getString("id").isNotBlank())
                    selected=null;showTechnical=false;history=false
                    notice=tr("تم إنشاء المهمة: ","Task created: ")+name
                    task="";taskName="";refresh++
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
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
                Text("Nexus Forge",style=MaterialTheme.typography.titleLarge)
                Text("Core Feedback",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                Button(onClick={create=true},enabled=!sending&&!state.busy&&!state.agentBusy&&result!=null,modifier=Modifier.weight(1f).heightIn(min=48.dp)){
                    Icon(Icons.Outlined.Add,null,modifier=Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text(tr("مهمة جديدة","New task"))
                }
                FilledTonalIconButton(onClick={refresh++},modifier=Modifier.size(48.dp),enabled=!sending){
                    Icon(Icons.Outlined.Refresh,tr("تحديث السجل","Refresh dashboard"))
                }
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
                            Column(Modifier.padding(6.dp),verticalArrangement=Arrangement.spacedBy(1.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                Text(r.getJSONArray(key).length().toString(),style=MaterialTheme.typography.titleLarge,color=MaterialTheme.colorScheme.primary)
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
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            FilterChip(selected=!history,onClick={history=false},label={Text(tr("المهام","Tasks"))})
            FilterChip(selected=history,onClick={history=true},label={Text(tr("الإصدارات والاستعادة","Build & recovery"))})
        }
        if(!history){
        val feedback=r.optJSONObject("feedback")
        if(feedback!=null){
            NexusGlassCard(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(tr("مقترحات تطوير من Nexus Core","Nexus Core improvement suggestions"),style=MaterialTheme.typography.titleMedium)
                    Text(tr("مبنية على سجل المهام المحلي؛ ليست تشخيصاً مؤكداً ولا تعديلات تلقائية.","Based on recorded local jobs; not confirmed diagnoses or automatic edits."),style=MaterialTheme.typography.bodySmall)
                    val items=feedback.optJSONArray("items")
                    if(items==null||items.length()==0){
                        Text(if(feedback.optString("state")=="LEDGER_UNAVAILABLE")tr("سجل الأدلة غير متاح","Evidence ledger unavailable")else tr("لا توجد ملاحظات مسجلة مؤهلة حالياً","No eligible recorded findings"),style=MaterialTheme.typography.labelMedium)
                    }else for(i in 0 until minOf(items.length(),3)){
                        val item=items.optJSONObject(i)?:continue
                        val proposedTitle=item.optString("title")
                        val proposedTask=item.optString("task")
                        if(item.optString("scope")!="docs"||proposedTitle.length !in 1..80||proposedTask.length !in 1..500)continue
                        HorizontalDivider()
                        Text(when(item.optString("code")){
                            "COVERAGE"->tr("تحقق من تغطية تسجيلات السوق","Review recording coverage")
                            "ENTRY_EVIDENCE"->tr("تحقق من أدلة قرارات الدخول","Review entry evidence")
                            "REPRODUCIBILITY"->tr("اختبر قابلية تكرار نتائج الأبحاث","Test research reproducibility")
                            "TOOLS_PARTIAL"->tr("تحقق من توفر أدوات التشغيل","Review runtime tool availability")
                            "WORKFLOW_PARTIAL"->tr("راجع النتيجة الجزئية للخطة","Review incomplete workflow")
                            else->tr("تحقق من فشل المهمة المسجل","Investigate recorded job failure")
                        },style=MaterialTheme.typography.titleSmall)
                        TechnicalText(item.optString("source_tool")+" · "+item.optString("source_status"))
                        Text(proposedTask,style=MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled=state.connected&&!sending&&!state.busy&&!state.agentBusy,onClick={
                            taskName=proposedTitle;task=proposedTask;kind="docs";create=true
                        },modifier=Modifier.fillMaxWidth()){
                            Text(tr("مراجعة مسودة تطوير","Review development draft"))
                        }
                    }
                }
            }
        }
        Text(tr("مهام التطوير","Development tasks"),style=MaterialTheme.typography.titleLarge)
        if(candidates.length()==0)Text(tr("لا يوجد مرشح مسجّل","No recorded candidates"))
        for(i in 0 until candidates.length()){
            val row=candidates.getJSONObject(i);val id=row.getString("id")
            key(id){
            NexusGlassCard(Modifier.fillMaxWidth()){
                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    val mainStatus=when{
                        row.getString("status") in badStages->row.getString("status")
                        row.getString("test")!="NOT_RECORDED"->row.getString("test")
                        row.getString("developer")!="NOT_RECORDED"->row.getString("developer")
                        row.getString("plan")!="NOT_RECORDED"->row.getString("plan")
                        else->row.getString("status")
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable{selected=if(selected==id)null else id;showTechnical=false},verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(taskTitle(row,arabic),style=MaterialTheme.typography.titleMedium.copy(textDirection=androidx.compose.ui.text.style.TextDirection.ContentOrLtr),maxLines=if(selected==id)Int.MAX_VALUE else 2,overflow=TextOverflow.Ellipsis)
                            Text(if(row.getString("scope")=="docs")tr("وثائق التطوير","Documentation") else tr("واجهة المحادثة","Chat UI"),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(if(selected==id)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,tr("تفاصيل المهمة","Task details"),modifier=Modifier.size(24.dp))
                    }
                    ForgeStage(tr("الحالة","State"),mainStatus,arabic)
                    TaskProgress(row,arabic,selected==id)
                    if(selected==id){
                        HorizontalDivider()
                        ForgeStage(tr("المراجعة","Review"),row.getString("status"),arabic)
                        ForgeStage(tr("التخطيط","Planning"),row.getString("plan"),arabic)
                        ForgePreflightPanel(state,arabic,id,refresh)
                        ForgePlannerPanel(state,arabic,id,row.getString("status"),row.getString("plan")) { refresh++ }
                        if(row.getString("developer")=="NOT_RECORDED") ForgeDeveloperPanel(state,arabic,id,row.getString("scope"),row.getString("status"),row.getString("plan")) { refresh++ }
                        if(row.getString("scope")=="chat-ui"){
                            ForgeStage(tr("تطبيق الكود","Code applied"),row.getString("developer"),arabic)
                            ForgeStage(tr("الاختبار","Test"),row.getString("test"),arabic)
                        }
                        if(row.getString("developer")=="CODE_APPLIED_UNTESTED" && row.getString("status")=="REVIEW_REQUIRED") ForgeTesterPanel(state,arabic,id) { refresh++ }
                        if(row.getString("scope")=="chat-ui" && row.getString("test")=="KOTLIN_TESTED" && row.getString("base")=="605c290a5d7f" && row.getString("status")=="REVIEW_REQUIRED") ForgeBuilderPanel(state,arabic,id) { refresh++ }
                        if(!row.isNull("test_ms"))Text(tr("مدة الاختبار: ","Test duration: ")+String.format(java.util.Locale.US,"%.1f s",row.getLong("test_ms")/1000.0),style=MaterialTheme.typography.labelMedium)
                        TextButton(onClick={showTechnical=!showTechnical}){Text(if(showTechnical)tr("إخفاء المعلومات التقنية","Hide technical details") else tr("المعلومات التقنية","Technical details"))}
                        if(showTechnical){
                            TechnicalText("ID: "+id)
                            TechnicalText("Base: "+row.getString("base"))
                            if(!row.isNull("source_digest"))TechnicalText("Source SHA256: "+row.getString("source_digest")+"…")
                        }
                        for(j in 0 until releases.length()){
                            val rel=releases.getJSONObject(j)
                            if(rel.getString("candidate")!=id)continue
                            HorizontalDivider()
                            Text(tr("سجل البناء","Build record"),style=MaterialTheme.typography.titleSmall)
                            if(showTechnical)TechnicalText(rel.getString("id"))
                            ForgeStage(tr("البناء","Build"),rel.getString("status"),arabic)
                            if(!rel.isNull("build_ms"))TechnicalText("Build: "+rel.getLong("build_ms")+" ms")
                            if(showTechnical&&!rel.isNull("apk_digest"))TechnicalText("APK SHA256: "+rel.getString("apk_digest")+"…")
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
        }
        } else {
        fun relatedTitle(cid:String):String {
            for(j in 0 until candidates.length()){val item=candidates.getJSONObject(j);if(item.getString("id")==cid)return taskTitle(item,arabic)}
            return tr("مهمة من سجل سابق","Earlier development task")
        }
        Text(tr("سجل الإصدارات","Release history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until releases.length()){
            val row=releases.getJSONObject(i)
            NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                ConversationText(relatedTitle(row.getString("candidate")),style=MaterialTheme.typography.titleMedium);ForgeStage(tr("البناء","Build"),row.getString("status"),arabic)
                if(!row.isNull("build_ms"))TechnicalText("Build: "+row.getLong("build_ms")+" ms")
            }}
        }
        Text(tr("سجل الاستعادة","Recovery history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until snapshots.length()){
            val row=snapshots.getJSONObject(i)
            NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                ConversationText(relatedTitle(row.getString("release").take(12)),style=MaterialTheme.typography.titleMedium);ForgeStage(tr("حفظ APK","APK snapshot"),row.getString("status"),arabic)
            }}
        }
    }
    }
}
