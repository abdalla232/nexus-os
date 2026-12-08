package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HeartbeatPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var refreshing by remember{mutableStateOf(false)}
    var showEvents by remember{mutableStateOf(false)}
    var revision by remember{mutableStateOf(0)}
    LaunchedEffect(state.connected,state.token,revision){
        data=null;error=""
        if(!state.connected)return@LaunchedEffect
        val token=state.token
        while(isActive){
            refreshing=true
            try{
                val result=managerRequest(token,"/heartbeat")
                check(state.connected&&state.token==token)
                check(result.getString("schema")=="nexus-heartbeat-v1")
                data=result;error=""
            }catch(e:CancellationException){throw e}
            catch(_:Exception){data=null;error=tr("تعذر قراءة نبض الجسر؛ لا يمكن تأكيد أنه يعمل.","Bridge heartbeat unavailable; running state unconfirmed.")}
            finally{refreshing=false}
            delay(15000)
        }
    }
    fun label(key:String)=when(key){
        "guardian"->"Guardian"
        "memory"->tr("الذاكرة","Memory")
        "codex"->"Codex"
        "jobs"->tr("سجل المهام","Job ledger")
        "turns"->tr("سجل المحادثة","Turn ledger")
        else->key
    }
    fun status(value:String)=when(value){
        "READY","OK"->tr("سليم","OK")
        "RUNNING"->tr("عملية محلية تعمل","Local process running")
        "NOT_STARTED"->tr("غير مشغّل (قد يكون طبيعياً)","Not started (may be normal)")
        "EXITED"->tr("انتهت العملية","Process exited")
        "PAUSED"->tr("موقوف","Paused")
        "LOW_MEMORY"->tr("ضغط ذاكرة","Low memory")
        "LEDGER_ERROR"->tr("خطأ في السجل","Ledger error")
        else->tr("غير مؤكد","Unknown")
    }
    fun eventName(value:String)=when(value){
        "STARTED"->tr("بدأت المراقبة","Monitoring started")
        "STOPPED"->tr("توقفت المراقبة","Monitoring stopped")
        "PREVIOUS_STOP_UNKNOWN"->tr("انقطاع سابق دون إغلاق مؤكد","Previous stop unconfirmed")
        "TICK_GAP"->tr("فجوة بين العينات","Sampling gap")
        "SAMPLE_FAILED"->tr("فشل قراءة الحالة","Sample failed")
        "SAMPLE_RECOVERED"->tr("استؤنفت قراءة الحالة","Sample recovered")
        else->tr("تغيّر الحالة","State changed")
    }
    val current=data
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            ModuleHeading("heartbeat","Nexus Heartbeat",tr("مراقبة محلية دورية","Periodic local observation"),Icons.Outlined.Memory)
            Text(tr("يأخذ الجسر عينة كل 60 ثانية أثناء عمله. لا تشغيل تلقائي للوكيل أو الصفقات أو أدوات الشبكة. لا ضمان لاستمرار الجسر إذا أوقفه Android.","The running bridge samples every 60 seconds. No automatic agent turns, trades or network tools. Android may stop the bridge."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)OutlinedButton(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            if(refreshing)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            OutlinedButton(enabled=state.connected&&!refreshing,onClick={revision++}){Text(tr("تحديث","Refresh"))}
            if(current!=null){
                Text(when{
                    current.optBoolean("storage_error")->tr("خطأ تخزين؛ المراقبة متوقفة","Storage error; monitoring stopped")
                    !current.optBoolean("enabled")->tr("غير مفعل","Disabled")
                    current.optBoolean("stale",true)->tr("العينة غير متاحة أو قديمة","Sample unavailable or stale")
                    !current.optBoolean("sample_ok")->tr("تعذر أخذ العينة","Sampling failed")
                    else->tr("المراقبة تعمل؛ آخر عينة صالحة","Monitoring active; latest sample valid")
                },style=MaterialTheme.typography.titleMedium)
                if(!current.optBoolean("enabled"))Text("NEXUS_HEARTBEAT_ENABLED=1",style=MaterialTheme.typography.bodySmall)
                if(!current.isNull("age_seconds")&&current.has("age_seconds"))Text(tr("عمر العينة: ","Sample age: ")+current.optLong("age_seconds")+" s")
                if(current.optLong("last_sample")>0)Text(DateFormat.getDateTimeInstance().format(Date(current.optLong("last_sample")*1000)),style=MaterialTheme.typography.labelSmall)
                if(current.optBoolean("enabled")&&!current.optBoolean("stale",true)&&current.optBoolean("sample_ok")){
                    current.optJSONObject("states")?.let{states->
                        for(key in listOf("guardian","memory","codex","jobs","turns")){
                            val value=states.optString(key,"UNKNOWN")
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Text(label(key),Modifier.weight(1f))
                                Text(status(value),color=if(value in setOf("LEDGER_ERROR","LOW_MEMORY","UNAVAILABLE","EXITED"))MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
                TextButton(onClick={showEvents=!showEvents}){Text(if(showEvents)tr("إخفاء الأحداث","Hide events")else tr("سجل الأحداث","Event history"))}
                if(showEvents){
                    val events=current.optJSONArray("events")
                    for(i in 0 until minOf(events?.length()?:0,48)){
                        val event=events!!.getJSONObject(i)
                        HorizontalDivider()
                        Text(eventName(event.optString("event")),style=MaterialTheme.typography.titleSmall)
                        if(event.optString("event")=="STATE_CHANGED")Text(label(event.optString("service"))+": "+status(event.optString("before"))+" → "+status(event.optString("after")),style=MaterialTheme.typography.bodySmall)
                        Text(DateFormat.getDateTimeInstance().format(Date(event.optLong("at")*1000)),style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick={open("system")}){Text("Supervisor")}
                OutlinedButton(onClick={open("jobs")}){Text("Jobs")}
                OutlinedButton(onClick={open("goals")}){Text(tr("الأهداف","Goals"))}
            }
        }
    }
}
