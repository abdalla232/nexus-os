package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun ProjectEnginePanel(state:NexusChatState,arabic:Boolean){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var projects by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var entries by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var id by remember{mutableStateOf("")}
    var relative by remember{mutableStateOf("")}
    var complete by remember{mutableStateOf(true)}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var createReview by remember{mutableStateOf<String?>(null)}
    var preview by remember{mutableStateOf<JSONObject?>(null)}
    var codeEnabled by remember{mutableStateOf(false)}
    var editor by remember{mutableStateOf<JSONObject?>(null)}
    var draft by remember{mutableStateOf("")}
    var review by remember{mutableStateOf<JSONObject?>(null)}
    var notice by remember{mutableStateOf("")}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    LaunchedEffect(state.connected,state.token){
        projects=emptyList();entries=emptyList();id="";relative="";ready=false;preview=null;createReview=null;codeEnabled=false;editor=null;draft="";review=null;notice=""
    }
    fun request(endpoint:String,body:JSONObject?=null,apply:(JSONObject)->Unit){
        if(!idle)return
        val token=state.token
        busy=true;error="";notice=""
        scope.launch{
            try{
                val result=managerRequest(token,endpoint,body)
                check(state.connected&&state.token==token)
                apply(result)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                projects=emptyList();entries=emptyList();id="";relative="";preview=null;ready=false;review=null
                error=tr("تعذر تأكيد الطلب. تحقق من تفعيل المحرك والصلاحيات وحدّث القائمة قبل إعادة المحاولة.","Request unconfirmed. Check feature flag and Guardian, then refresh before retrying.")
            }finally{busy=false}
        }
    }
    fun catalog(){
        request("/projects"){result->
            check(result.getString("schema")=="nexus-projects-v1")
            codeEnabled=result.optBoolean("code_edits_enabled",false)
            val a=result.getJSONArray("projects");check(a.length()<=9)
            projects=List(a.length()){a.getJSONObject(it)}
            entries=emptyList();id="";relative="";ready=true
        }
    }
    fun tree(project:String,path:String){
        request("/projects/tree",JSONObject().put("id",project).put("path",path).put("approved",true)){result->
            check(result.getString("id")==project&&result.getString("path")==path)
            val a=result.getJSONArray("entries");check(a.length()<=80)
            entries=List(a.length()){a.getJSONObject(it)}
            id=project;relative=path;complete=result.getBoolean("complete")
        }
    }
    fun read(path:String){
        val project=id
        request("/projects/read",JSONObject().put("id",project).put("path",path).put("approved",true)){result->
            check(result.getString("id")==project&&result.getString("path")==path&&result.getBoolean("local_preview_only"))
            check(result.getString("text").toByteArray(Charsets.UTF_8).size<=16384)
            preview=result
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Project Engine",style=MaterialTheme.typography.titleMedium)
            Text(tr("إنشاء مشروع Python جديد وتصفح ملفات Nexus محلياً للقراءة فقط.","Create a Python starter and browse Nexus files in read-only mode."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي المشاريع","Collapse projects")else tr("إدارة المشاريع","Manage projects"))}
            if(expanded){
                OutlinedButton(enabled=idle,onClick={catalog()}){Text(tr("تحديث المشاريع","Refresh projects"))}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(notice.isNotBlank())Text(notice,style=MaterialTheme.typography.bodySmall)
                if(ready&&!codeEnabled)Text(tr("التحرير مغلق: NEXUS_CODE_EDITS_ENABLED=1","Editing disabled: NEXUS_CODE_EDITS_ENABLED=1"),style=MaterialTheme.typography.bodySmall)
                if(!ready)Text("NEXUS_PROJECTS_ENABLED=1",style=MaterialTheme.typography.bodySmall)
                if(ready){
                    OutlinedTextField(name,{name=it.take(40)},singleLine=true,label={Text(tr("اسم مشروع جديد بالإنجليزية","New project slug"))},modifier=Modifier.fillMaxWidth())
                    Button(enabled=idle&&Regex("[a-z][a-z0-9-]{0,39}").matches(name)&&name!="nexus-current"&&projects.size<9,onClick={createReview=name}){Text(tr("إنشاء مشروع Python","Create Python starter"))}
                    for(project in projects){
                        val projectId=project.getString("id")
                        TextButton(enabled=idle,onClick={tree(projectId,"")}){Text(projectId+" · "+if(project.getString("kind")=="CHECKOUT")tr("نسخة Nexus الحالية","Current Nexus checkout")else tr("مشروع محلي","Local project"))}
                    }
                    if(id.isNotBlank()){
                        HorizontalDivider()
                        Text(id+"/"+relative,style=MaterialTheme.typography.labelMedium)
                        if(relative.isNotEmpty())TextButton(enabled=idle,onClick={tree(id,relative.substringBeforeLast('/',""))}){Text(tr("المجلد الأعلى","Parent folder"))}
                        if(!complete)Text(tr("القائمة محدودة؛ ليست جرداً كاملاً.","Listing is bounded, not a complete inventory."),style=MaterialTheme.typography.bodySmall)
                        for(entry in entries){
                            val filename=entry.getString("name")
                            val path=if(relative.isEmpty())filename else relative+"/"+filename
                            val directory=entry.getString("kind")=="DIRECTORY"
                            TextButton(enabled=idle&&(directory||entry.optBoolean("readable")),onClick={if(directory)tree(id,path)else read(path)}){
                                Text(if(directory)filename+"/" else filename+" · "+entry.optLong("bytes")+" B")
                            }
                        }
                    }
                }
            }
        }
    }
    createReview?.let{project->
        AlertDialog(onDismissRequest={createReview=null},title={Text(tr("تأكيد إنشاء المشروع","Confirm project creation"))},
            text={Text(tr("إنشاء مجلد جديد باسم ","Create a new folder named ")+project+"\n~/nexus-builder/projects-v1/"+project+"\nREADME.md + main.py\n"+tr("لا تشغيل ولا استبدال لملفات موجودة.","No execution or replacement of existing files."))},
            confirmButton={TextButton(enabled=idle,onClick={
                createReview=null
                request("/projects/create",JSONObject().put("name",project).put("approved",true)){result->
                    check(result.getString("id")==project&&result.getBoolean("created")&&!result.getBoolean("executed"))
                    name="";ready=false;projects=emptyList();entries=emptyList();id="";relative=""
                }
            }){Text(tr("إنشاء","Create"))}},
            dismissButton={TextButton(onClick={createReview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    preview?.let{file->
        AlertDialog(onDismissRequest={preview=null},title={Text(file.getString("path"))},text={
            Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(tr("معاينة محلية فقط؛ قد يحتوي الملف على أسرار.","Local preview only; the file may contain secrets."),style=MaterialTheme.typography.bodySmall)
                Text(file.getLong("bytes").toString()+" B · SHA-256",style=MaterialTheme.typography.labelSmall)
                Text(file.getString("sha256"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.labelSmall)
                HorizontalDivider()
                Text(file.getString("text"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={TextButton(onClick={preview=null}){Text(tr("إغلاق","Close"))}},
            dismissButton={
                if(codeEnabled&&file.getString("id")!="nexus-current"&&file.getString("path") in setOf("main.py","README.md")&&file.getLong("bytes")<=8192)
                    TextButton(enabled=idle,onClick={editor=file;draft=file.getString("text");review=null;preview=null}){Text(tr("تحرير","Edit"))}
            })
    }
    editor?.let{file->
        val project=file.getString("id")
        val path=file.getString("path")
        val original=file.getString("text")
        val valid=draft!=original&&draft.toByteArray(Charsets.UTF_8).size<=8192
        fun body()=JSONObject().put("id",project).put("path",path).put("base_sha256",file.getString("sha256")).put("text",draft).put("approved",true)
        AlertDialog(onDismissRequest={if(!busy){editor=null;draft="";review=null}},title={Text("Code Engine · "+path)},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(project,style=MaterialTheme.typography.labelMedium)
                Text(tr("تعديل محلي فقط؛ لا استدعاء Codex ولا تنفيذ للكود.","Local edit only; no Codex call or code execution."),style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(draft,{draft=it.take(8192);review=null},enabled=idle,label={Text(tr("المحتوى المقترح","Proposed content"))},textStyle=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace),minLines=6,maxLines=12,modifier=Modifier.fillMaxWidth())
                Text(draft.toByteArray(Charsets.UTF_8).size.toString()+" / 8192 B",style=MaterialTheme.typography.labelSmall)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                review?.let{proposal->
                    HorizontalDivider()
                    Text(tr("معاينة الفرق — لم يحفظ بعد","Diff preview — not saved"),style=MaterialTheme.typography.titleSmall)
                    if(proposal.getBoolean("syntax_checked"))Text(tr("نجح فحص الصياغة فقط؛ لا اختبار تشغيل.","Syntax check only; no execution test."),style=MaterialTheme.typography.bodySmall)
                    Text(proposal.getString("diff"),fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)
                    Text("SHA-256: "+proposal.getString("new_sha256"),style=MaterialTheme.typography.labelSmall)
                    Text(tr("الحفظ يستبدل الملف المحدد فقط ويحتفظ بنسخة احتياطية. الموافقة صالحة لخمس دقائق.","Save replaces only this file, retains a backup, and requires approval within five minutes."),style=MaterialTheme.typography.bodySmall)
                }
            }
        },confirmButton={
            val proposal=review
            if(proposal==null)TextButton(enabled=idle&&ready&&valid,onClick={
                request("/projects/code/preview",body()){result->
                    if(result.has("error")){
                        review=null
                        error=when(result.optString("error")){
                            "CODE_SYNTAX"->tr("صياغة Python غير صالحة؛ صحح الكود وأعد المعاينة.","Invalid Python syntax; correct the code and preview again.")
                            "CODE_SIZE","CODE_DIFF_LIMIT"->tr("تجاوز التعديل الحجم المسموح.","Edit exceeds the size limit.")
                            "CODE_TEXT"->tr("المحتوى يتضمن محارف غير مدعومة.","Unsupported text characters.")
                            else->tr("لم يتغير المحتوى.","Content unchanged.")
                        }
                    }else{
                    check(result.getString("id")==project&&result.getString("path")==path&&result.getString("base_sha256")==file.getString("sha256")&&!result.getBoolean("applied"))
                    check(result.getString("ticket").length==32&&result.getString("new_sha256").length==64&&result.getString("diff").toByteArray(Charsets.UTF_8).size<=32768)
                    review=result
                    }
                }
            }){Text(tr("معاينة الفرق","Preview diff"))}
            else TextButton(enabled=idle&&ready&&valid,onClick={
                request("/projects/code/apply",body().put("ticket",proposal.getString("ticket"))){result->
                    check(result.getBoolean("applied")&&!result.getBoolean("executed")&&result.getString("id")==project&&result.getString("path")==path&&result.getString("sha256")==proposal.getString("new_sha256"))
                    notice=tr("تم الحفظ. النسخة الاحتياطية: ","Saved. Backup: ")+project+"/"+result.getString("backup")
                    editor=null;draft="";review=null;ready=false;entries=emptyList();id="";relative=""
                }
            }){Text(tr("اعتماد وحفظ","Approve and save"))}
        },dismissButton={TextButton(enabled=!busy,onClick={editor=null;draft="";review=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
