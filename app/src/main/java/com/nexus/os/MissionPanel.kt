package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun MissionPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val choices=linkedMapOf("python_check" to tr("فحص Python","Python check"),
        "tools_check" to tr("فحص أدوات Termux","Termux tools check"),
        "workspace_check" to tr("فحص مساحة مؤقتة","Temporary workspace check"),
        "session_research" to tr("بحث جلسة ورقية محفوظة","Review saved paper session"),
        "project_syntax_check" to tr("فحص صياغة المشروع","Project syntax check"),
        "project_regression_check" to tr("اختبارات المشروع","Project regression checks"),
        "build_environment_check" to tr("فحص بيئة البناء","Build environment check"))
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var enabled by remember{mutableStateOf(false)}
    var expanded by rememberSaveable{mutableStateOf(false)}
    var title by rememberSaveable{mutableStateOf("")}
    var steps by remember{mutableStateOf<List<String>>(emptyList())}
    var pending by remember{mutableStateOf<Pair<String,JSONObject>?>(null)}
    var error by remember{mutableStateOf("")}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    suspend fun load(token:String){
        val result=managerRequest(token,"/missions")
        check(state.connected&&state.token==token)
        check(result.getString("schema")=="nexus-missions-v1"&&!result.getBoolean("automatic_execution"))
        val a=result.getJSONArray("missions");check(a.length()<=8)
        rows=List(a.length()){i->a.getJSONObject(i).also{check(it.getJSONArray("steps").length() in 1..4)}}
        enabled=result.getBoolean("enabled");ready=true
    }
    fun refresh(){
        if(!idle)return
        busy=true;ready=false;error=""
        val token=state.token
        scope.launch{
            try{load(token)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("تعذر قراءة سجل المهام الممتدة.","Mission registry unavailable.")}
            finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){
        rows=emptyList();ready=false;enabled=false;pending=null
        if(state.connected)refresh()
    }
    fun mutate(path:String,body:JSONObject){
        if(!idle||!ready||!enabled)return
        val token=state.token
        busy=true;error=""
        scope.launch{
            try{
                managerRequest(token,path,body)
                check(state.connected&&state.token==token)
                if(path=="/missions/create"){title="";steps=emptyList()}
                load(token)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){ready=false;error=tr("لم يتأكد التغيير. حدّث السجل وافحص Jobs قبل أي إجراء جديد.","Change unconfirmed. Refresh and inspect Jobs before further action.")}
            finally{busy=false}
        }
    }
    fun label(value:String)=when(value){
        "PENDING"->tr("لم تبدأ","Pending")
        "UNCONFIRMED"->tr("إرسال غير مؤكد — لا تعد التشغيل","Dispatch uncertain — do not retry")
        "AWAITING_RECEIPT"->tr("بانتظار مراجعة النتيجة","Awaiting receipt review")
        "COMPLETE"->tr("مكتملة بسجل التنفيذ","Receipt-confirmed")
        "BLOCKED"->tr("توقفت — النتيجة غير ناجحة أو مفقودة","Blocked — failed or missing receipt")
        else->value
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Mission Engine",style=MaterialTheme.typography.titleMedium)
            Text(tr("مهام ممتدة من 1–4 خطوات محفوظة محلياً؛ لا إعادة تشغيل أو انتقال تلقائي.","Durable missions of 1–4 steps; no automatic replay or progression."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي المهام الممتدة","Collapse missions")else tr("إدارة المهام الممتدة","Manage missions"))}
            if(expanded){
                OutlinedButton(enabled=idle,onClick={refresh()}){Text(tr("تحديث السجل","Refresh registry"))}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(ready&&!enabled)Text("NEXUS_GOALS_ENABLED=1",style=MaterialTheme.typography.bodySmall)
                if(ready&&enabled){
                    OutlinedTextField(title,{title=it.take(120)},label={Text(tr("عنوان المهمة","Mission title"))},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                    for((id,name) in choices){
                        if(id !in steps)TextButton(enabled=idle&&steps.size<4,onClick={steps=steps+id}){Text("+ "+name)}
                    }
                    steps.forEachIndexed{i,id->
                        Row(Modifier.fillMaxWidth()){
                            Text((i+1).toString()+". "+choices[id],Modifier.weight(1f))
                            TextButton(enabled=idle,onClick={steps=steps.filterNot{it==id}}){Text(tr("إزالة","Remove"))}
                        }
                    }
                    Button(enabled=idle&&title.isNotBlank()&&steps.isNotEmpty()&&rows.size<8,onClick={
                        pending="/missions/create" to JSONObject().put("title",title.trim()).put("steps",JSONArray(steps)).put("approved",true)
                    }){Text(tr("حفظ مهمة جديدة","Save new mission"))}
                    for(row in rows){
                        HorizontalDivider()
                        Text(row.getString("title"),style=MaterialTheme.typography.titleMedium)
                        val a=row.getJSONArray("steps")
                        val entries=List(a.length()){a.getJSONObject(it)}
                        val done=entries.count{it.getString("state")=="COMPLETE"}
                        LinearProgressIndicator(progress={done.toFloat()/entries.size},modifier=Modifier.fillMaxWidth())
                        Text("${done}/${entries.size}")
                        entries.forEachIndexed{i,step->
                            Text((i+1).toString()+". "+(choices[step.getString("tool")]?:step.getString("tool")))
                            Text(label(step.getString("state")),style=MaterialTheme.typography.bodySmall)
                            if(!step.isNull("job"))TechnicalText(step.getString("job"))
                        }
                        val next=entries.firstOrNull{it.getString("state")!="COMPLETE"}
                        val nextState=next?.getString("state")
                        fun review(action:String){
                            pending="/missions/change" to JSONObject().put("id",row.getString("id")).put("revision",row.getInt("revision")).put("action",action).put("approved",true)
                        }
                        if(nextState=="PENDING")Button(enabled=idle,onClick={review("start")}){Text(tr("مراجعة وتشغيل الخطوة التالية","Review and run next step"))}
                        if(nextState=="AWAITING_RECEIPT")OutlinedButton(enabled=idle,onClick={review("reconcile")}){Text(tr("مراجعة سجل التنفيذ","Check job receipt"))}
                        TextButton(onClick={open("jobs")}){Text(tr("فتح سجل Jobs","Open Jobs"))}
                        TextButton(enabled=idle,onClick={review("delete")}){Text(tr("حذف المهمة الممتدة","Delete mission"))}
                    }
                }
            }
        }
    }
    pending?.let{(path,body)->
        val action=body.optString("action")
        val message=when(action){
            "start"->tr("تشغيل الخطوة التالية فقط وفق Guardian. لا تنفيذ للخطوات اللاحقة دون موافقة جديدة.","Run only the next step under Guardian. Later steps require new approval.")
            "reconcile"->tr("مراجعة سجل المهمة المرتبط بمعرّف التنفيذ؛ لا تشغيل أو إعادة محاولة.","Inspect the bound job receipt; no execution or retry.")
            "delete"->tr("حذف سجل المهمة الممتدة فقط. لا يحذف أو يلغي Jobs. راجع أي تنفيذ غير مؤكد أولاً.","Delete only the mission record, not Jobs. Review uncertain dispatches first.")
            else->tr("حفظ المهمة وخطواتها بالترتيب. لا تشغيل الآن.","Save the mission and its ordered steps. No execution now.")
        }
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("تأكيد المهمة الممتدة","Confirm mission action"))},text={Text(message)},
            confirmButton={TextButton(enabled=idle&&ready&&enabled,onClick={pending=null;mutate(path,body)}){Text(tr("تأكيد","Confirm"))}},
            dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
