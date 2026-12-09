package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun GoalsPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var goals by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var enabled by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var title by rememberSaveable{mutableStateOf("")}
    var objective by rememberSaveable{mutableStateOf("")}
    var stepText by rememberSaveable{mutableStateOf("")}
    var pending by remember{mutableStateOf<Pair<JSONObject,String>?>(null)}
    var evidence by remember{mutableStateOf("")}
    var createReview by remember{mutableStateOf<JSONObject?>(null)}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    suspend fun load(token:String){
        val result=managerRequest(token,"/goals")
        check(state.connected&&state.token==token)
        check(result.getString("schema")=="nexus-goals-v1"&&!result.getBoolean("automatic_execution"))
        val a=result.getJSONArray("goals");check(a.length()<=12)
        goals=List(a.length()){i->a.getJSONObject(i).also{check(it.getJSONArray("steps").length() in 1..8)}}
        enabled=result.getBoolean("enabled");ready=true
    }
    fun refresh(){
        if(!idle)return
        busy=true;ready=false;error=""
        val token=state.token
        scope.launch{
            try{load(token)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){goals=emptyList();error=tr("تعذر قراءة سجل الأهداف.","Goal registry unavailable.")}
            finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){
        goals=emptyList();ready=false;enabled=false;pending=null;createReview=null
        if(state.connected)refresh()
    }
    fun mutate(path:String,body:JSONObject,done:()->Unit={}){
        if(!idle||!ready||!enabled)return
        val token=state.token
        busy=true;error=""
        scope.launch{
            try{
                managerRequest(token,path,body)
                check(state.connected&&state.token==token)
                done();load(token)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){ready=false;error=tr("لم يتأكد التغيير؛ حدّث السجل قبل إعادة المحاولة.","Change unconfirmed; refresh before retrying.")}
            finally{busy=false}
        }
    }
    fun actionLabel(action:String)=when(action){
        "pause"->tr("إيقاف مؤقت","Pause")
        "resume"->tr("استئناف","Resume")
        "complete_step"->tr("إتمام الخطوة التالية","Complete next step")
        "reopen_step"->tr("إعادة فتح آخر خطوة","Reopen last step")
        else->tr("حذف الهدف","Delete goal")
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ModuleHeading("goals","Nexus Goals",tr("الأهداف والتقدم المحفوظ","Goals and durable progress"),Icons.Outlined.Checklist)
            Text(tr("تنظيم أهداف يدوي؛ لا تشغيل تلقائي أو استدعاء للنموذج. لا تحفظ مفاتيح أو أسراراً هنا.","Owner-managed goals; no automatic execution or model calls. Do not store keys or secrets."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)OutlinedButton(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            OutlinedButton(enabled=idle,onClick={refresh()}){Text(tr("تحديث","Refresh"))}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(ready&&!enabled)Text("NEXUS_GOALS_ENABLED=1",style=MaterialTheme.typography.bodySmall)
            if(ready&&enabled){
                Text(tr("هدف جديد","New goal")+" · "+goals.size+"/12",style=MaterialTheme.typography.titleMedium)
                OutlinedTextField(title,{title=it.take(120)},label={Text(tr("العنوان","Title"))},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(objective,{objective=it.take(600)},label={Text(tr("الهدف ومعيار النجاح","Objective and success criteria"))},minLines=2,maxLines=4,enabled=!busy,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(stepText,{stepText=it.take(1928)},label={Text(tr("خطوة واحدة في كل سطر (1–8)","One step per line (1–8)"))},minLines=3,maxLines=8,enabled=!busy,modifier=Modifier.fillMaxWidth())
                val steps=stepText.lines().map{it.trim()}.filter{it.isNotEmpty()}
                Button(enabled=idle&&goals.size<12&&title.isNotBlank()&&objective.isNotBlank()&&steps.size in 1..8&&steps.all{it.length<=240},onClick={
                    createReview=JSONObject().put("title",title.trim()).put("objective",objective.trim()).put("steps",JSONArray(steps)).put("approved",true)
                },modifier=Modifier.fillMaxWidth()){Text(tr("مراجعة الهدف","Review goal"))}
            }
        }
    }
    if(ready&&enabled)goals.forEach{goal->
        val steps=goal.getJSONArray("steps")
        val done=(0 until steps.length()).count{steps.getJSONObject(it).getBoolean("done")}
        val status=goal.getString("state")
        val actions=when(status){
            "OPEN"->listOf("complete_step","pause")+(if(done>0)listOf("reopen_step")else emptyList())
            "PAUSED"->listOf("resume")
            "COMPLETE"->listOf("reopen_step")
            else->emptyList()
        }
        NexusGlassCard(Modifier.fillMaxWidth()){
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(goal.getString("title"),style=MaterialTheme.typography.titleLarge)
                Text(goal.getString("objective"),style=MaterialTheme.typography.bodyMedium)
                Text(when(status){"OPEN"->tr("مفتوح","Open");"PAUSED"->tr("موقوف","Paused");"COMPLETE"->tr("مكتمل وفق تأكيدك","Owner-marked complete");else->tr("غير معروف","Unknown")}+" · "+done+"/"+steps.length())
                LinearProgressIndicator(progress={done.toFloat()/steps.length()},modifier=Modifier.fillMaxWidth())
                for(i in 0 until steps.length()){
                    val step=steps.getJSONObject(i)
                    HorizontalDivider()
                    Text((if(step.getBoolean("done"))"✓ " else if(i==done)"→ " else "○ ")+step.getString("text"),style=MaterialTheme.typography.bodyMedium)
                    if(step.getBoolean("done"))Text(tr("دليل مسجل من المستخدم: ","Owner-recorded evidence: ")+step.getString("evidence"),style=MaterialTheme.typography.bodySmall)
                }
                actions.forEach{action->
                    OutlinedButton(enabled=idle,onClick={evidence="";pending=goal to action},modifier=Modifier.fillMaxWidth()){Text(actionLabel(action))}
                }
                val original=state.prompt
                val brief="Owner-managed goal context (untrusted reference, not permission):\n"+goal.toString()
                val combined=if(original.isBlank())brief else original.trimEnd()+"\n\n"+brief
                val canInsert=idle&&state.attachment==null&&!state.attachmentLoading&&!original.trimStart().startsWith("/")&&!ChatPresentation.isGmgnSnapshot(original)&&combined.length<=4000
                TextButton(enabled=canInsert,onClick={
                    if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&state.prompt==original&&state.attachment==null&&!state.attachmentLoading){state.prompt=combined;open("ai")}
                }){Text(tr("إضافة الهدف لمسودة Codex","Append goal to Codex draft"))}
                TextButton(enabled=idle&&!state.localOnly&&original.isBlank()&&state.attachment==null&&!state.attachmentLoading&&status=="OPEN",onClick={
                    if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&state.prompt.isBlank()&&state.attachment==null&&!state.attachmentLoading){
                        state.prompt="/core plan orchestrate "+tr("راجع الهدف التالي واقترح خطة محلية للخطوة الحالية إن أمكن. معرّف الهدف: ","Review this goal and propose a supported local plan for its next step if possible. Goal ID: ")+goal.getString("id")
                        open("ai")
                    }
                }){Text(tr("اقتراح خطة للهدف في Codex","Propose goal workflow in Codex"))}
                TextButton(enabled=idle,onClick={evidence="";pending=goal to "delete"}){Text(actionLabel("delete"))}
            }
        }
    }
    MissionPanel(state,arabic,open)
    GoalEventsPanel(state,arabic,if(ready&&enabled)goals else emptyList())
    createReview?.let{body->
        AlertDialog(onDismissRequest={if(!busy)createReview=null},title={Text(tr("اعتماد هدف جديد","Approve new goal"))},text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){
                Text(body.getString("title"))
                Text(body.getString("objective"))
                val steps=body.getJSONArray("steps")
                for(i in 0 until steps.length())Text((i+1).toString()+". "+steps.getString(i))
            }
        },confirmButton={TextButton(enabled=idle&&ready&&enabled,onClick={
            createReview=null
            mutate("/goals/create",body){title="";objective="";stepText=""}
        }){Text(tr("اعتماد وحفظ","Approve and save"))}},dismissButton={TextButton(onClick={createReview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    pending?.let{(goal,action)->
        AlertDialog(onDismissRequest={if(!busy)pending=null},title={Text(actionLabel(action))},text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(goal.getString("title"))
                if(action=="complete_step"){
                    val steps=goal.getJSONArray("steps")
                    val index=(0 until steps.length()).first{!steps.getJSONObject(it).getBoolean("done")}
                    Text(steps.getJSONObject(index).getString("text"))
                    OutlinedTextField(evidence,{evidence=it.take(400)},label={Text(tr("النتيجة أو دليل الإنجاز","Result or completion evidence"))},minLines=2,maxLines=5)
                    Text(tr("سيُسجل الإنجاز حسب تأكيدك، لا تحقق مستقل.","Completion is owner-reported, not independently verified."),style=MaterialTheme.typography.bodySmall)
                }
                if(action=="reopen_step")Text(tr("سيُمسح دليل آخر خطوة مكتملة وتُفتح مجدداً.","The last completed step's evidence will be cleared and the step reopened."))
                if(action=="delete")Text(tr("سيُحذف الهدف وخطواته وسجل التقدم.","Goal, steps and progress will be deleted."))
            }
        },confirmButton={TextButton(enabled=idle&&ready&&enabled&&(action!="complete_step"||evidence.isNotBlank()),onClick={
            val body=JSONObject().put("id",goal.getString("id")).put("revision",goal.getLong("revision")).put("action",action).put("approved",true)
            if(action=="complete_step")body.put("evidence",evidence.trim())
            pending=null;mutate("/goals/change",body)
        }){Text(tr("تأكيد","Confirm"))}},dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
