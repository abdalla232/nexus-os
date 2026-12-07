package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

private data class ScriptEntry(val id:String, val ar:String, val en:String, val scope:String, val description:String, val requires:String, val policy:String, val timeout:Int)
private data class SkillEntry(val id:String, val present:Boolean)
private data class RunEntry(val id:String, val script:String, val status:String, val ms:Long, val log:String) {
    val active get() = status in setOf("QUEUED", "RUNNING", "STOPPING")
}

private suspend fun managerRequest(token:String, path:String, body:JSONObject?=null):JSONObject = withContext(Dispatchers.IO) {
    val c=URL("http://127.0.0.1:18765"+path).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        c.instanceFollowRedirects=false; c.useCaches=false; c.connectTimeout=5000; c.readTimeout=10000
        c.setRequestProperty("Authorization","Bearer "+token)
        if(body!=null){
            c.requestMethod="POST"; c.doOutput=true
            c.setRequestProperty("Content-Type","application/json")
            val bytes=body.toString().toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use{it.write(bytes)}
        }
        check(c.responseCode==200){"Bridge HTTP "+c.responseCode}
        JSONObject(c.inputStream.bufferedReader().use{it.readText()})
    }finally{c.disconnect()}
}

@Composable
internal fun NexusApps(arabic:Boolean, open:(String)->Unit) {
    fun tr(a:String,e:String)=if(arabic)a else e
    var query by remember{mutableStateOf("")}
    OutlinedTextField(query,{query=it.take(80)},singleLine=true,label={Text(tr("ابحث في التطبيقات","Search apps"))},modifier=Modifier.fillMaxWidth(),leadingIcon={Icon(Icons.Outlined.Search,null)})
    val groups=listOf(
        tr("مساحة العمل","Workspace") to listOf("ai","files","terminal","tasks","activity","library"),
        tr("السوق والأبحاث","Market & research") to listOf("gmgn","trading","paper","auto","shrine"),
        tr("أدوات التطوير","Developer tools") to listOf("tools","scripts","skills","jobs","forge"),
        tr("النظام والحماية","System & security") to listOf("system","guardian","recovery","settings","updates"))
    val extra=listOf(Tile("library","مكتبتي","Library",Icons.Outlined.Folder),
        Tile("scripts","السكربتات","Scripts",Icons.Outlined.Code),Tile("jobs","سجل التنفيذ","Jobs",Icons.Outlined.History))
    val all=tiles+extra
    var hasMatches = false
    groups.forEach{(name,ids)->
        val matching=ids.mapNotNull{id->all.firstOrNull{it.id==id}}.filter{it.ar.contains(query,true)||it.en.contains(query,true)||it.id.contains(query,true)}
        if(matching.isNotEmpty()){
            hasMatches = true
            NexusSection(name)
            matching.forEach{t->ModuleRow(t.id,tr(t.ar,t.en),when(t.id){
                "gmgn"->tr("بيانات السوق والاشتراك","Market data & subscription")
                "shrine"->tr("رصد الصفقات حسب عملة التسعير","Observe trades in the pool quote currency")
                "paper"->tr("محفظة وصفقات افتراضية","Virtual wallet & positions")
                "auto"->tr("مختبر مراقبة وقرارات","Research monitor & decisions")
                "files"->tr("الملفات والمحرر","Files & editor")
                "trading"->tr("المتابعة والمحاكاة","Watchlist & paper scenarios")
                "forge"->tr("مرشحات التطوير","Development candidates")
                else->tr("وحدة Nexus","Nexus module")
            },t.icon){open(t.id)}}
        }
    }
    if (!hasMatches) NexusStatus(tr("لا توجد تطبيقات مطابقة", "No matching apps"))
}

@Composable
internal fun NexusManager(state:NexusChatState, arabic:Boolean, section:String, foreground:Boolean, open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic) ar else en
    val scope=rememberCoroutineScope()
    var scripts by remember {mutableStateOf<List<ScriptEntry>>(emptyList())}
    var skills by remember {mutableStateOf<List<SkillEntry>>(emptyList())}
    var jobs by remember {mutableStateOf<List<RunEntry>>(emptyList())}
    var error by remember {mutableStateOf("")}
    var pending by remember {mutableStateOf<ScriptEntry?>(null)}
    var sending by remember {mutableStateOf(false)}
    var loaded by remember {mutableStateOf(false)}
    var ledgerError by remember {mutableStateOf(false)}
    var persistent by remember {mutableStateOf(false)}
    suspend fun loadJobs(token:String){
        val response=managerRequest(token,"/jobs")
        ledgerError=response.optBoolean("ledger_error")
        persistent=response.optBoolean("persistent")
        val a=response.getJSONArray("jobs")
        check(a.length()<=20)
        jobs=List(a.length()){i->val j=a.getJSONObject(i);RunEntry(j.getString("id"),j.getString("script"),j.getString("status"),j.getLong("elapsed_ms"),j.optString("log").take(4096))}
    }
    LaunchedEffect(state.connected,state.token,section,foreground){
        if (!foreground) return@LaunchedEffect
        loaded=false;error="";scripts=emptyList();skills=emptyList();jobs=emptyList()
        if(!state.connected)return@LaunchedEffect
        val token=state.token
        while(isActive){
            try{
                if(!loaded || section=="scripts"){
                    val c=managerRequest(token,"/catalog")
                    val s=c.getJSONArray("scripts")
                    val k=c.getJSONArray("skills")
                    check(s.length()<=10 && k.length()<=20)
                    scripts=List(s.length()){i->val v=s.getJSONObject(i);ScriptEntry(v.getString("id"),v.getString("ar"),v.getString("en"),v.getString("scope"),v.optString("description"),v.optString("requires"),v.optString("policy_state","UNKNOWN"),v.optInt("timeout_seconds",0))}
                    skills=List(k.length()){i->val v=k.getJSONObject(i);SkillEntry(v.getString("id"),v.getBoolean("present"))}
                    loaded=true
                }
                if (section != "skills") loadJobs(token)
                error=""
                if (section == "skills") return@LaunchedEffect
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Bridge unavailable"}
            delay(if(jobs.any{it.active}) 700 else 3000)
        }
    }
    pending?.let{entry->
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("موافقة على التنفيذ","Approve execution"))},
            text={Text(tr("تشغيل مهمة مدمجة ضمن الصلاحيات الحالية. النطاق: ","Run a built-in task under current permissions. Scope: ")+entry.scope+"\n"+entry.description+"\n"+entry.requires)},
            confirmButton={TextButton(onClick={
                pending=null;sending=true
                val token=state.token
                scope.launch{
                    try{
                        managerRequest(token,"/jobs/start",JSONObject().put("script",entry.id).put("approved",true))
                        loadJobs(token);open("jobs")
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){error=e.message?:"Start failed"}
                    finally{sending=false}
                }
            }){Text(tr("موافق، تشغيل","Approve and run"))}},
            dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(when(section){"skills"->"Nexus Skills";"jobs"->"Nexus Jobs";else->"Nexus Scripts"},style=MaterialTheme.typography.headlineSmall)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(onClick={open("scripts")}){Text(tr("السكربتات","Scripts"))}
                TextButton(onClick={open("skills")}){Text(tr("المهارات","Skills"))}
                TextButton(onClick={open("jobs")}){Text(tr("المهام","Jobs"))}
            }
            if(!state.connected){
                Text(tr("اربط Nexus AI أولاً.","Pair Nexus AI first."))
                Button(onClick={open("ai")}){Text(tr("فتح الوكيل","Open agent"))}
            }else if(!loaded&&error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
            if(ledgerError) Text(tr("تعذر حفظ السجل. تم منع بدء مهام جديدة.","Job ledger failed. New jobs blocked."),color=MaterialTheme.colorScheme.error)
            if(section!="jobs") OutlinedButton(onClick={open("library")},modifier=Modifier.fillMaxWidth()){Text(tr("مكتبتي — استيراد محتوى","My library — import content"))}
            when(section){
                "skills"->{
                    Text(tr("مهارات المشروع المثبتة، فهرس فقط؛ لا يتم تشغيلها أو تثبيت غيرها.","Project skill catalog only; no activation or installation."))
                    skills.forEach { item ->
                        HorizontalDivider()
                        ListItem(headlineContent = { TechnicalText(item.id) },
                            supportingContent = { Text(if(item.present) tr("مثبتة في المشروع", "Installed in project") else tr("غير موجودة", "Missing")) },
                            leadingContent = { ModuleIcon("skills", Icons.Outlined.Extension, Modifier.size(40.dp)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent))
                    }
                }
                "jobs"->{
                    Text(if(persistent) tr("آخر 20 مهمة محفوظة محلياً في Termux.","Last 20 jobs stored locally in Termux.") else tr("السجل مؤقت.","Temporary log."))
                    if(jobs.isEmpty()&&loaded)Text(tr("لا توجد مهام بعد","No jobs yet"))
                    jobs.forEach{item->
                        HorizontalDivider()
                        Text(scripts.firstOrNull{it.id==item.script}?.let{if(arabic)it.ar else it.en}?:item.script,style=MaterialTheme.typography.titleMedium)
                        TechnicalText(item.status+" · "+item.ms+" ms")
                        if(item.log.isNotBlank())TechnicalText(item.log)
                        if(item.active)OutlinedButton(enabled=item.status!="STOPPING"&&!sending,onClick={
                            sending=true;val token=state.token
                            scope.launch{
                                try{managerRequest(token,"/jobs/stop",JSONObject().put("id",item.id));loadJobs(token)}
                                catch(e:CancellationException){throw e}
                                catch(e:Exception){error=e.message?:"Stop failed"}
                                finally{sending=false}
                            }
                        }){Text(tr("إيقاف","Stop"))}
                    }
                }
                else->{
                    Text(tr("سجل القدرات · حالة الإذن تتحدث من Guardian؛ متطلبات التشغيل لم تُفحص.","Capability registry · live Guardian permissions; runtime prerequisites not checked."))
                    scripts.forEach{item->
                        HorizontalDivider();Text(if(arabic)item.ar else item.en,style=MaterialTheme.typography.titleMedium)
                        Text(item.scope,style=MaterialTheme.typography.labelMedium)
                        if(item.description.isNotBlank()) Text(item.description,style=MaterialTheme.typography.bodySmall)
                        if(item.requires.isNotBlank()) Text(tr("المتطلبات: ","Requires: ")+item.requires,style=MaterialTheme.typography.bodySmall)
                        Text(when(item.policy){"ALLOWED"->tr("مسموح بطلب الموافقة","Eligible for approval");"DENIED"->tr("الصلاحية غير مفعلة","Permission denied");else->tr("موقوف أو غير متاح","Paused or unavailable")},style=MaterialTheme.typography.labelMedium,color=if(item.policy=="ALLOWED")MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        if(item.timeout>0)Text(tr("مهلة التنفيذ: ","Timeout: ")+item.timeout+" s",style=MaterialTheme.typography.labelSmall)
                        Button(enabled=item.policy=="ALLOWED"&&state.connected&&!state.busy&&!sending&&!ledgerError&&jobs.none{it.active},onClick={pending=item}){Text(tr("تشغيل","Run"))}
                    }
                }
            }
        }
    }
}
