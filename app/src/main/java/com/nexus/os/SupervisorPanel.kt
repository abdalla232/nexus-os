package com.nexus.os

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Locale

private data class DeviceSample(val total:Long,val available:Long,val low:Boolean,val thermal:Int?,
    val storage:Long,val pssKb:Long?,val cpuMs:Long,val clockMs:Long)

private fun deviceSample(context:Context):DeviceSample{
    val am=context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mem=ActivityManager.MemoryInfo().also{am.getMemoryInfo(it)}
    val pm=context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val thermal=if(Build.VERSION.SDK_INT>=29)runCatching{pm.currentThermalStatus}.getOrNull()else null
    val pss=runCatching{Debug.getPss()}.getOrNull()
    return DeviceSample(mem.totalMem,mem.availMem,mem.lowMemory,thermal,
        StatFs(context.filesDir.absolutePath).availableBytes,pss,Process.getElapsedCpuTime(),SystemClock.elapsedRealtime())
}

private suspend fun supervisorRequest(token:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/supervisor").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=3000
        c.setRequestProperty("Authorization","Bearer "+token)
        check(c.responseCode==200){"Supervisor HTTP "+c.responseCode}
        JSONObject(c.inputStream.bufferedReader().use{it.readText()})
    }finally{c.disconnect()}
}

private fun formatBytes(value:Long?):String=if(value==null||value<0)"—" else
    if(value>=1073741824L)String.format(Locale.US,"%.2f GiB",value/1073741824.0)
    else String.format(Locale.US,"%.0f MiB",value/1048576.0)

private fun JSONObject.bytes(key:String):Long?=if(isNull(key))null else optLong(key,-1).takeIf{it>=0}

@Composable
private fun MonitorValue(label:String,value:String){
    Column(verticalArrangement=Arrangement.spacedBy(2.dp)){
        Text(label,style=MaterialTheme.typography.labelMedium)
        TechnicalText(value,style=MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun SupervisorPanel(state:NexusChatState,arabic:Boolean,battery:Int?,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current.applicationContext
    var device by remember{mutableStateOf<DeviceSample?>(null)}
    var appCpu by remember{mutableStateOf<Double?>(null)}
    var remote by remember{mutableStateOf<JSONObject?>(null)}
    var remoteError by remember{mutableStateOf("")}
    var deviceError by remember{mutableStateOf(false)}
    LaunchedEffect(Unit){
        while(isActive){
            try{
                val next=withContext(Dispatchers.IO){deviceSample(context)}
                val previous=device
                if(previous!=null && next.clockMs>previous.clockMs){
                    appCpu=100.0*(next.cpuMs-previous.cpuMs)/(next.clockMs-previous.clockMs)
                }
                device=next;deviceError=false
            }catch(e:CancellationException){throw e}
            catch(_:Exception){device=null;appCpu=null;deviceError=true}
            delay(5000)
        }
    }
    LaunchedEffect(state.connected,state.token){
        remote=null;remoteError=""
        if(!state.connected)return@LaunchedEffect
        val token=state.token
        while(isActive){
            try{
                remote=supervisorRequest(token);remoteError=""
            }catch(e:CancellationException){throw e}
            catch(e:Exception){remote=null;remoteError=e.message?:"Bridge unavailable"}
            delay(5000)
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            ModuleHeading("system","Nexus Supervisor",tr("مراقبة موارد الجهاز","Device resource monitor"),Icons.Outlined.Memory)
            Text(tr("قياسات مباشرة كل 5 ثوان أثناء فتح هذه الشاشة.","Live samples every 5 seconds while this screen is open."))
            TechnicalText("Android "+Build.VERSION.RELEASE+" · "+Build.SUPPORTED_ABIS.joinToString())
            if(deviceError)Text(tr("تعذر قراءة معلومات الجهاز","Device telemetry unavailable"),color=MaterialTheme.colorScheme.error)
            val d=device
            if(d!=null){
                val fraction=if(d.total>0)(1.0-d.available.toDouble()/d.total).coerceIn(0.0,1.0).toFloat()else 0f
                MonitorValue(tr("RAM المتاحة / الكلية","Available / total RAM"),formatBytes(d.available)+" / "+formatBytes(d.total))
                LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
                Text(if(d.low)tr("Android يبلغ عن ضغط ذاكرة","Android reports low memory")else tr("لا يوجد إنذار ذاكرة من Android","No Android low-memory alert"))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Column(Modifier.weight(1f)){MonitorValue(tr("ذاكرة تطبيق Nexus (PSS)","Nexus app memory (PSS)"),formatBytes(d.pssKb?.times(1024)))}
                    Column(Modifier.weight(1f)){MonitorValue(tr("CPU التطبيق / نواة واحدة","App CPU / one core"),appCpu?.let{String.format(Locale.US,"%.1f%%",it)}?:"—")}
                }
                val thermal=when(d.thermal){
                    0->tr("طبيعية","None")
                    1->tr("خفيفة","Light")
                    2->tr("متوسطة","Moderate")
                    3->tr("شديدة","Severe")
                    4->tr("حرجة","Critical")
                    5->tr("طارئة","Emergency")
                    6->tr("إغلاق حراري","Shutdown")
                    else->tr("غير متاحة","Unavailable")
                }
                Text(tr("الحالة الحرارية: ","Thermal status: ")+thermal,
                    color=if((d.thermal?:0)>=3)MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                if((d.thermal?:0)>=3)Text(tr("يُنصح بتأجيل الأعمال الثقيلة. لا يتم إيقاف التطبيقات الأخرى.","Defer heavy work. Other apps are not stopped."),style=MaterialTheme.typography.bodySmall)
                MonitorValue(tr("مساحة التخزين المتاحة","Available storage"),formatBytes(d.storage))
                MonitorValue(tr("البطارية","Battery"),battery?.let{it.toString()+"%"}?:"—")
            }else if(!deviceError)LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(tr("CPU هنا خاص بتطبيق Nexus فقط، وليس إجمالي المعالج. قد يتجاوز 100% باستخدام أكثر من نواة.","CPU here measures only Nexus, not whole-device utilization. Multiple cores can exceed 100%."),style=MaterialTheme.typography.bodySmall)
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("محرك Termux وCodex","Termux bridge & Codex"),style=MaterialTheme.typography.titleLarge)
            if(!state.connected){
                Text(tr("الربط غير مفعّل","Not paired"))
                OutlinedButton(onClick={open("ai")}){Text(tr("فتح الوكيل","Open agent"))}
            }else if(remoteError.isNotBlank())Text(remoteError,color=MaterialTheme.colorScheme.error)
            else if(remote==null)LinearProgressIndicator(Modifier.fillMaxWidth())
            remote?.let{r->
                Text(tr("اتصال الجسر المحلي ناجح","Local bridge reachable"))
                MonitorValue(tr("مدة عمل الجسر","Bridge uptime"),r.optLong("uptime_s").toString()+" s")
                MonitorValue(tr("ذاكرة عملية الجسر (RSS)","Bridge process memory (RSS)"),formatBytes(r.bytes("bridge_rss_bytes")))
                MonitorValue(tr("CPU الجسر / نواة واحدة","Bridge CPU / one core"),
                    if(r.isNull("bridge_cpu_one_core_pct"))"—" else String.format(Locale.US,"%.1f%%",r.optDouble("bridge_cpu_one_core_pct")))
                MonitorValue(tr("عملية Codex المحلية","Local Codex process"),r.optString("codex_process","UNKNOWN"))
                Text(tr("لا يثبت هذا وصول النموذج السحابي. قياس الذاكرة لا يشمل جميع العمليات الفرعية.","This does not establish cloud model reachability. Memory excludes other child processes."),style=MaterialTheme.typography.bodySmall)
                Text(if(r.optBoolean("chat_active"))tr("محادثة نشطة","Chat active")else tr("لا توجد محادثة نشطة","No active chat"))
                val gate=r.optString("admission")
                Text(when(gate){
                    "LOW_MEMORY"->tr("منع بدء المهام: ضغط الذاكرة","New jobs blocked: low memory")
                    "OK"->tr("فحص الذاكرة يسمح بالمهام","Memory admission OK")
                    else->tr("ذاكرة الجسر غير معروفة؛ الاختبارات الخفيفة فقط","Bridge memory unknown; lightweight diagnostics only")
                },color=if(gate=="LOW_MEMORY")MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                val m=r.optJSONObject("memory")
                MonitorValue(tr("RAM المتاحة وفق Termux","Available RAM reported by Termux"),formatBytes(m?.bytes("available_bytes")))
                Text(tr("Guardian: ","Guardian: ")+when{
                    !r.optBoolean("guardian_ready")->tr("غير متاح","Unavailable")
                    r.optBoolean("guardian_paused")->tr("متوقف","Paused")
                    else->tr("جاهز","Ready")
                })
                if(r.optBoolean("ledger_error"))Text(tr("خطأ في سجل المهام","Job ledger error"),color=MaterialTheme.colorScheme.error)
                HorizontalDivider()
                MonitorValue(tr("المهام النشطة","Active jobs"),r.optInt("active_jobs").toString())
                MonitorValue(tr("انقطعت / فشلت (السجل الأخير)","Interrupted / failed (recent ledger)"),
                    r.optInt("interrupted_jobs").toString()+" / "+r.optInt("failed_jobs"))
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick={open("jobs")}){Text("Jobs")}
                OutlinedButton(onClick={open("heartbeat")}){Text("Heartbeat")}
                OutlinedButton(onClick={open("guardian")}){Text("Guardian")}
            }
        }
    }
}
