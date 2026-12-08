package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun GoalEventsPanel(state:NexusChatState,arabic:Boolean,goals:List<JSONObject>){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var chosen by remember{mutableStateOf<JSONObject?>(null)}
    var trigger by remember{mutableStateOf("AFTER_60S")}
    var pending by remember{mutableStateOf<Pair<JSONObject,String>?>(null)}
    var revision by remember{mutableStateOf(0)}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    suspend fun load(token:String){
        val result=managerRequest(token,"/goals/events")
        check(state.connected&&state.token==token)
        check(result.getJSONArray("tasks").length()<=12&&!result.getBoolean("automatic_goal_completion"))
        data=result
    }
    LaunchedEffect(expanded,state.connected,state.token,revision){
        data=null;error="";chosen=null;pending=null
        if(!expanded||!state.connected)return@LaunchedEffect
        val token=state.token
        while(isActive){
            if(!busy){
                try{load(token)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){data=null;error=tr("سجل الجدولة غير متاح.","Schedule registry unavailable.")}
            }
            delay(10000)
        }
    }
    fun mutate(path:String,body:JSONObject){
        if(!idle)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{
                managerRequest(token,path,body)
                check(state.connected&&state.token==token)
                load(token)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){data=null;error=tr("لم يتأكد التغيير؛ حدّث السجل قبل المحاولة.","Change unconfirmed; refresh before retry.")}
            finally{busy=false}
        }
    }
    fun triggerLabel(value:String)=when(value){
        "AFTER_60S"->tr("بعد دقيقة","After 1 minute")
        "AFTER_300S"->tr("بعد 5 دقائق","After 5 minutes")
        else->tr("عند عينة سليمة جديدة","Next healthy sample")
    }
    fun stateLabel(value:String)=when(value){
        "ARMED"->tr("بانتظار الشرط","Waiting")
        "RUNNING"->tr("قيد التسجيل","Recording")
        "COMPLETE"->tr("تم حفظ التقرير","Evidence saved")
        "CANCELLED"->tr("ملغاة","Cancelled")
        "EXPIRED"->tr("انتهت المهلة","Expired")
        "INTERRUPTED"->tr("انقطعت؛ لا إعادة تلقائية","Interrupted; no auto replay")
        else->tr("غير مؤكد","Unknown")
    }
    val current=data
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("جدولة مهام الهدف","Goal evidence scheduling"),style=MaterialTheme.typography.titleLarge)
            Text(tr("التقاط تقرير صحة محلي مرة واحدة وربطه بالخطوة الحالية. لا استدعاء للنموذج ولا صفقات أو إكمال تلقائي للهدف.","Capture one local health report linked to the current step. No model calls, trades or automatic goal completion."),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي الجدولة","Collapse")else tr("فتح الجدولة","Open schedules"))}
            if(expanded){
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                OutlinedButton(enabled=idle,onClick={revision++}){Text(tr("تحديث","Refresh"))}
                if(current!=null){
                    val active=current.getJSONArray("tasks")
                    val waiting=(0 until active.length()).any{active.getJSONObject(it).optString("state") in setOf("ARMED","RUNNING")}
                    if(!current.optBoolean("enabled"))Text(if(current.optBoolean("storage_error"))tr("خطأ تخزين؛ الجدولة متوقفة.","Storage error; scheduling stopped.")else "NEXUS_GOAL_EVENTS_ENABLED=1")
                    if(current.optBoolean("enabled")){
                        goals.filter{it.getString("state")=="OPEN"}.forEach{goal->
                            OutlinedButton(enabled=idle&&!waiting&&active.length()<12,onClick={trigger="AFTER_60S";chosen=goal},modifier=Modifier.fillMaxWidth()){Text(tr("جدولة تقرير: ","Schedule report: ")+goal.getString("title"))}
                        }
                    }
                    for(i in 0 until active.length()){
                        val row=active.getJSONObject(i)
                        val goal=goals.firstOrNull{it.getString("id")==row.getString("goal")}
                        HorizontalDivider()
                        Text(goal?.getString("title")?:row.getString("goal"),style=MaterialTheme.typography.titleSmall)
                        Text(triggerLabel(row.getString("trigger"))+" · "+stateLabel(row.getString("state")))
                        Text(tr("الخطوة: ","Step: ")+(row.getInt("step")+1)+" · rev "+row.getLong("revision"),style=MaterialTheme.typography.labelSmall)
                        row.optJSONObject("result")?.let{result->
                            Text(DateFormat.getDateTimeInstance().format(Date(result.getLong("sample_at")*1000)),style=MaterialTheme.typography.labelSmall)
                            val states=result.getJSONObject("states")
                            Text(listOf("guardian","memory","codex","jobs","turns").joinToString("\n"){it+": "+states.optString(it)},style=MaterialTheme.typography.bodySmall)
                            Text(tr("هذا دليل رصد فقط؛ راجع الخطوة قبل إتمامها.","Observation evidence only; review the step before completion."),style=MaterialTheme.typography.labelSmall)
                        }
                        val rowState=row.getString("state")
                        if(rowState!="RUNNING")TextButton(enabled=idle,onClick={pending=row to if(rowState=="ARMED")"cancel" else "delete"}){Text(if(rowState=="ARMED")tr("إلغاء الجدولة","Cancel schedule")else tr("حذف السجل","Delete receipt"))}
                    }
                }
            }
        }
    }
    chosen?.let{goal->
        AlertDialog(onDismissRequest={chosen=null},title={Text(tr("اعتماد تقرير مؤجل","Approve deferred report"))},text={
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(goal.getString("title"))
                val steps=goal.getJSONArray("steps")
                val index=(0 until steps.length()).firstOrNull{!steps.getJSONObject(it).getBoolean("done")}
                if(index!=null)Text(steps.getJSONObject(index).getString("text"))
                for(item in listOf("AFTER_60S","AFTER_300S","NEXT_HEALTHY_SAMPLE")){
                    Row{RadioButton(trigger==item,{trigger=item});Text(triggerLabel(item))}
                }
                Text(tr("تنتهي الموافقة بعد 30 دقيقة، أو عند تغيّر الهدف أو منع الإذن أو إعادة تشغيل الجسر. لا إعادة تلقائية.","Approval expires after 30 minutes, goal change, permission denial or bridge restart. No automatic replay."),style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={TextButton(enabled=idle&&current?.optBoolean("enabled")==true,onClick={
            chosen=null
            mutate("/goals/events/arm",JSONObject().put("goal",goal.getString("id")).put("revision",goal.getLong("revision")).put("trigger",trigger).put("approved",true))
        }){Text(tr("اعتماد","Approve"))}},dismissButton={TextButton(onClick={chosen=null}){Text(tr("إلغاء","Cancel"))}})
    }
    pending?.let{(row,action)->
        AlertDialog(onDismissRequest={pending=null},title={Text(if(action=="cancel")tr("إلغاء الجدولة؟","Cancel schedule?")else tr("حذف السجل؟","Delete receipt?"))},text={Text(row.getString("id"))},confirmButton={
            TextButton(enabled=idle,onClick={pending=null;mutate("/goals/events/change",JSONObject().put("id",row.getString("id")).put("action",action).put("approved",true))}){Text(tr("تأكيد","Confirm"))}
        },dismissButton={TextButton(onClick={pending=null}){Text(tr("رجوع","Back"))}})
    }
}
