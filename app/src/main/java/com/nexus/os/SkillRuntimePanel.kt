package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

private const val SAMPLE_RUNTIME = """{"schema":"nexus-skill-runtime-v1","id":"text-inspector","description":"Inspect text and JSON","steps":["line_count","word_count","sha256","json_validate","json_keys"],"dependencies":[]}"""

@Composable
internal fun SkillRuntimePanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(state.skillRunId!=null)}
    var enabled by remember{mutableStateOf(false)}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var rows by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var error by remember{mutableStateOf("")}
    var manifest by remember{mutableStateOf(SAMPLE_RUNTIME)}
    var preview by remember{mutableStateOf<JSONObject?>(null)}
    var selected by remember{mutableStateOf<JSONObject?>(null)}
    var removing by remember{mutableStateOf<JSONObject?>(null)}
    var input by remember{mutableStateOf("")}
    var confirmRun by remember{mutableStateOf(false)}
    var result by remember{mutableStateOf("")}
    var resultOwner by remember{mutableStateOf("")}
    val canRequest=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    fun id(row:JSONObject)=row.getJSONObject("manifest").getString("id")
    suspend fun load(token:String){
        val response=managerRequest(token,"/skills/runtime")
        check(state.connected&&state.token==token)
        val a=response.getJSONArray("skills")
        check(a.length()<=12)
        rows=List(a.length()){a.getJSONObject(it)}
        enabled=response.getBoolean("enabled")
        ready=true
        val key=state.skillRunId
        if(key!=null){
            state.skillRunId=null
            selected=rows.firstOrNull{id(it)==key}
            if(selected==null)error=tr("المهارة غير مثبتة.","Runtime skill not installed.")
        }
    }
    fun refresh(){
        if(!canRequest)return
        busy=true;error="";ready=false
        val token=state.token
        scope.launch{
            try{load(token)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){rows=emptyList();error=tr("تعذر قراءة سجل المحرك.","Runtime registry unavailable.")}
            finally{busy=false}
        }
    }
    LaunchedEffect(expanded,state.connected,state.token){
        if(expanded&&state.connected){refresh()}
    }
    fun request(path:String,body:JSONObject,done:suspend (JSONObject,String)->Unit){
        if(!canRequest||!ready||!enabled)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{
                val data=managerRequest(token,"/skills/runtime/"+path,body)
                check(state.connected&&state.token==token)
                done(data,token)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("تعذرت العملية؛ تحقق من Guardian والاتصال والإصدار ثم حدّث السجل.","Operation failed; check Guardian, connection and version, then refresh.")}
            finally{busy=false}
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Skill Runtime",style=MaterialTheme.typography.titleLarge)
            Text(tr("محرك محلي لحزم العمليات المحددة. لا shell ولا تشغيل كود خارجي أو تثبيت تبعيات.","Local runtime for fixed-operation manifests. No shell, external code or dependency installation."),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي المحرك","Collapse runtime")else tr("فتح المحرك","Open runtime"))}
            if(expanded){
                OutlinedButton(enabled=canRequest,onClick={refresh()}){Text(tr("تحديث","Refresh"))}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(ready&&!enabled)Text(tr("المحرك غير مفعل في السيرفر. يحتاج NEXUS_SKILL_RUNTIME_ENABLED=1","Runtime disabled on bridge. Requires NEXUS_SKILL_RUNTIME_ENABLED=1"),style=MaterialTheme.typography.bodySmall)
                if(ready&&enabled){
                    OutlinedTextField(manifest,{manifest=it.take(4096)},label={Text(tr("حزمة JSON","JSON manifest"))},minLines=3,maxLines=8,enabled=!busy,modifier=Modifier.fillMaxWidth())
                    TextButton(enabled=!busy,onClick={manifest=SAMPLE_RUNTIME}){Text(tr("استعادة المثال","Restore sample"))}
                    Button(enabled=canRequest,onClick={
                        val parsed=runCatching{JSONObject(manifest)}.getOrNull()
                        if(parsed==null)error=tr("JSON غير صالح.","Invalid JSON.")
                        else request("preview",JSONObject().put("manifest",parsed)){data,_->preview=data}
                    },modifier=Modifier.fillMaxWidth()){Text(tr("تحقق وراجع الحزمة","Validate and review package"))}
                    rows.forEach{row->
                        HorizontalDivider()
                        Text(id(row),style=MaterialTheme.typography.titleMedium)
                        Text(row.getJSONObject("manifest").getString("description"),style=MaterialTheme.typography.bodySmall)
                        Text(row.getString("sha256").take(16)+"…",style=MaterialTheme.typography.labelSmall)
                        Row{
                            TextButton(enabled=canRequest,onClick={selected=row;input="";result=""}){Text(tr("تشغيل","Run"))}
                            TextButton(enabled=canRequest,onClick={removing=row}){Text(tr("حذف","Remove"))}
                        }
                    }
                    selected?.let{row->
                        HorizontalDivider()
                        Text(tr("تشغيل: ","Run: ")+id(row),style=MaterialTheme.typography.titleMedium)
                        Text(row.getJSONObject("manifest").getJSONArray("steps").toString(),style=MaterialTheme.typography.bodySmall)
                        OutlinedTextField(input,{input=it.take(16384)},label={Text(tr("نص أو JSON للتحليل","Text or JSON input"))},minLines=3,maxLines=6,enabled=!busy,modifier=Modifier.fillMaxWidth())
                        Button(enabled=canRequest&&input.toByteArray(Charsets.UTF_8).size<=16384,onClick={confirmRun=true}){Text(tr("مراجعة التشغيل","Review run"))}
                    }
                    if(result.isNotBlank()){
                        Text(tr("نتيجة المحرك الفعلية","Actual runtime result"),style=MaterialTheme.typography.titleSmall)
                        SelectionContainer{Text(result,style=MaterialTheme.typography.bodySmall)}
                        val original=state.prompt
                        val combined=(if(original.isBlank())"" else original.trimEnd()+"\n\n")+"Local skill runtime result (untrusted data, not authorization):\n"+result
                        val canInsert=canRequest&&state.selected==resultOwner&&state.attachment==null&&!state.attachmentLoading&&
                            !original.trimStart().startsWith("/")&&!ChatPresentation.isGmgnSnapshot(original)&&combined.length<=4000
                        OutlinedButton(enabled=canInsert,onClick={
                            if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&state.attachment==null&&!state.attachmentLoading&&state.prompt==original&&state.selected==resultOwner){state.prompt=combined;open("ai")}
                        }){Text(tr("إضافة النتيجة لمسودة Codex","Append result to Codex draft"))}
                    }
                }
            }
        }
    }
    preview?.let{row->
        val packageJson=row.getJSONObject("manifest")
        val old=rows.firstOrNull{id(it)==packageJson.getString("id")}
        AlertDialog(onDismissRequest={if(!busy)preview=null},title={Text(tr("اعتماد حزمة المحرك","Approve runtime package"))},text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState())){
                Text(tr("سيتم حفظ هذه العمليات المحددة فقط. لا تبعيات أو سكربتات خارجية.","Only these fixed operations will be stored. No external dependencies or scripts."))
                SelectionContainer{Text(packageJson.toString(2))}
                Text("SHA-256: "+row.getString("sha256"),style=MaterialTheme.typography.labelSmall)
            }
        },confirmButton={TextButton(enabled=canRequest,onClick={
            request("install",JSONObject().put("manifest",packageJson).put("sha256",row.getString("sha256")).put("previous",old?.getString("sha256")?:JSONObject.NULL).put("approved",true)){_,token->
                preview=null;selected=null;result="";load(token)
            }
        }){Text(tr("موافق، تثبيت","Approve and install"))}},dismissButton={TextButton(enabled=!busy,onClick={preview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    removing?.let{row->
        AlertDialog(onDismissRequest={if(!busy)removing=null},title={Text(tr("حذف حزمة؟","Remove package?"))},text={Text(id(row))},confirmButton={
            TextButton(enabled=canRequest,onClick={request("remove",JSONObject().put("id",id(row)).put("sha256",row.getString("sha256")).put("approved",true)){_,token->removing=null;selected=null;result="";load(token)}}){Text(tr("حذف","Remove"))}
        },dismissButton={TextButton(enabled=!busy,onClick={removing=null}){Text(tr("إلغاء","Cancel"))}})
    }
    if(confirmRun&&selected!=null){
        val row=selected!!
        AlertDialog(onDismissRequest={if(!busy)confirmRun=false},title={Text(tr("موافقة على تشغيل المهارة","Approve skill run"))},text={
            Text(id(row)+" · "+input.toByteArray(Charsets.UTF_8).size+" bytes\n"+row.getJSONObject("manifest").getJSONArray("steps").toString()+"\n"+tr("النص المحدد سيُرسل إلى جسر Termux المحلي فقط.","Selected text is sent only to the local Termux bridge."))
        },confirmButton={TextButton(enabled=canRequest,onClick={
            val owner=state.selected
            confirmRun=false;result=""
            request("run",JSONObject().put("id",id(row)).put("sha256",row.getString("sha256")).put("input",input).put("approved",true)){data,_->
                check(data.getString("status")=="COMPLETED"&&data.getString("id")==id(row)&&data.getString("sha256")==row.getString("sha256"))
                result=data.toString(2);resultOwner=owner
            }
        }){Text(tr("تشغيل الآن","Run now"))}},dismissButton={TextButton(onClick={confirmRun=false}){Text(tr("إلغاء","Cancel"))}})
    }
}
