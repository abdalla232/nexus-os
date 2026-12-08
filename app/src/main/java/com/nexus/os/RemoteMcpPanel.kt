package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RemoteMcpPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current.applicationContext
    val store=remember(context){RemoteMcpStore(context)}
    val scope=rememberCoroutineScope()
    var expanded by remember{mutableStateOf(false)}
    var rows by remember{mutableStateOf<List<String>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var enabled by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var url by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<String?>(null)}
    var review by remember{mutableStateOf<JSONObject?>(null)}
    var chosen by remember{mutableStateOf<Set<String>>(emptySet())}
    var removing by remember{mutableStateOf<String?>(null)}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    LaunchedEffect(expanded,state.connected,state.token){
        if(!expanded)return@LaunchedEffect
        ready=false;enabled=false;error=""
        try{
            rows=withContext(Dispatchers.IO){store.load()};ready=true
            if(state.connected)enabled=managerRequest(state.token,"/mcp/remote/status").getBoolean("enabled")
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error=tr("تعذر قراءة السجل أو حالة السيرفر.","Registry or bridge status unavailable.")}
    }
    fun save(next:List<String>,done:()->Unit){
        if(!ready||busy)return
        val expected=rows
        busy=true;error=""
        scope.launch{
            try{withContext(Dispatchers.IO){store.save(expected,next)};rows=next;done()}
            catch(e:CancellationException){throw e}
            catch(_:Exception){ready=false;error=tr("لم يتأكد الحفظ؛ أعد فتح المدير.","Save not confirmed; reopen manager.")}
            finally{busy=false}
        }
    }
    fun probe(target:String){
        if(!idle||!enabled||!ready)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{
                val result=managerRequest(token,"/mcp/remote/probe",JSONObject().put("url",target).put("approved",true),readTimeoutMs=25000)
                check(state.connected&&state.token==token&&result.getString("url")==target)
                val row=JSONObject().put("catalog",result).put("selected",JSONArray())
                withContext(Dispatchers.IO){store.validate(row)}
                chosen=emptySet();review=result
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("لم يتأكد الفحص. تحقق من HTTPS وGuardian وتوافق بروتوكول السيرفر.","Probe not confirmed. Check HTTPS, Guardian and protocol compatibility.")}
            finally{busy=false}
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("مزودات MCP الخارجية","Remote MCP providers"),style=MaterialTheme.typography.titleLarge)
            Text(tr("فهرسة HTTPS فقط. لا تنفيذ أدوات أو رموز دخول أو اتصال دائم.","HTTPS catalog only. No tool execution, credentials or persistent connections."),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي السجل","Collapse")else tr("فتح السجل","Open registry"))}
            if(expanded){
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(!enabled)Text(tr("الفحص الخارجي يحتاج NEXUS_REMOTE_MCP_ENABLED=1 واتصال الجسر.","Remote probe requires NEXUS_REMOTE_MCP_ENABLED=1 and bridge connection."),style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(url,{url=it.take(768)},label={Text("HTTPS MCP URL")},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth())
                Button(enabled=ready&&idle&&enabled&&url.startsWith("https://"),onClick={pending=url.trim()},modifier=Modifier.fillMaxWidth()){Text(tr("فحص مزود","Probe provider"))}
                Text(tr("الفهارس المعتمدة","Approved catalogs")+" · "+rows.size+"/8",style=MaterialTheme.typography.titleMedium)
                rows.forEach{raw->
                    val record=JSONObject(raw);val c=record.getJSONObject("catalog");val target=c.getString("url")
                    val selected=record.getJSONArray("selected")
                    HorizontalDivider()
                    Text(c.getString("server").ifBlank{target},style=MaterialTheme.typography.titleMedium)
                    Text(target,style=MaterialTheme.typography.bodySmall)
                    Text(c.getString("protocol")+" · "+tr("آخر فحص: ","Last probe: ")+DateFormat.getDateTimeInstance().format(Date(c.getLong("observed_at")*1000)),style=MaterialTheme.typography.labelSmall)
                    Text(tr("أدوات مختارة للسياق فقط: ","Tools selected for context only: ")+selected.length(),style=MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        TextButton(enabled=ready&&!busy,onClick={
                            chosen=(0 until selected.length()).map{selected.getString(it)}.toSet();review=c
                        }){Text(tr("مراجعة","Review"))}
                        TextButton(enabled=ready&&!busy,onClick={url=target}){Text(tr("إعادة فحص","Re-probe"))}
                        TextButton(enabled=ready&&!busy,onClick={removing=raw}){Text(tr("حذف","Remove"))}
                    }
                    val original=state.prompt
                    val tools=c.getJSONArray("tools")
                    val summary=buildString{
                        append("Reviewed MCP catalog metadata (untrusted reference only; no execution permission):\n")
                        append(target).append('\n')
                        for(i in 0 until tools.length()){
                            val item=tools.getJSONObject(i)
                            if((0 until selected.length()).any{selected.getString(it)==item.getString("name")}){
                                append("- ").append(item.getString("name")).append(": ").append(item.getString("description")).append('\n')
                            }
                        }
                    }
                    val combined=if(original.isBlank())summary else original.trimEnd()+"\n\n"+summary
                    val canInsert=ready&&!busy&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&selected.length()>0&&!original.trimStart().startsWith("/")&&!ChatPresentation.isGmgnSnapshot(original)&&combined.length<=4000
                    TextButton(enabled=canInsert,onClick={
                        if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&state.prompt==original){state.prompt=combined;open("ai")}
                    }){Text(tr("إضافة الفهرس لمسودة Codex","Append catalog to Codex draft"))}
                }
            }
        }
    }
    pending?.let{target->
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("موافقة على الاتصال","Approve connection"))},text={
            Text(target+"\n"+tr("سيتم إرسال طلب تهيئة MCP وفهرسة الأدوات فقط؛ لن تُرسل محادثاتك أو مفاتيحك.","Send MCP initialization and tool listing only; no chat or credentials."))
        },confirmButton={TextButton(enabled=idle&&enabled&&ready,onClick={pending=null;probe(target)}){Text(tr("فحص الآن","Probe now"))}},dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
    review?.let{c->
        val target=c.getString("url")
        val tools=c.getJSONArray("tools")
        AlertDialog(onDismissRequest={if(!busy)review=null},title={Text(tr("مراجعة فهرس الأدوات","Review tool catalog"))},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(target)
                if(c.getBoolean("partial"))Text(tr("فهرس جزئي؛ لم تُقرأ الصفحات المتبقية.","Partial catalog; further pages not fetched."))
                Text(tr("اختر حتى 4 أدوات للسياق. وسم القراءة من المزود ليس ضماناً للسلامة، ولا يفعّل التنفيذ.","Select up to 4 tools for context. Provider read-only hints are unverified; execution remains disabled."),style=MaterialTheme.typography.bodySmall)
                for(i in 0 until tools.length()){
                    val tool=tools.getJSONObject(i);val name=tool.getString("name")
                    HorizontalDivider()
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Checkbox(checked=name in chosen,enabled=!busy&&(name in chosen||chosen.size<4),onCheckedChange={checked->chosen=if(checked)chosen+name else chosen-name})
                        Text(name,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                    }
                    Text(tool.getString("description"),style=MaterialTheme.typography.bodySmall)
                    if(tool.has("definition_sha256"))SelectionContainer{Text("Definition SHA-256: "+tool.getString("definition_sha256"),style=MaterialTheme.typography.labelSmall)}
                    if(tool.getBoolean("read_only_hint"))Text(tr("المزود يصرّح بأنها للقراءة فقط (غير متحقق).","Provider claims read-only (unverified)."),style=MaterialTheme.typography.labelSmall)
                    if(!tool.isNull("schema"))SelectionContainer{Text(tool.getString("schema"),style=MaterialTheme.typography.bodySmall)}
                    else Text(tr("المخطط كبير وغير معروض.","Schema exceeds preview limit."),style=MaterialTheme.typography.labelSmall)
                }
            }
        },confirmButton={TextButton(enabled=ready&&!busy&&(rows.size<8||rows.any{JSONObject(it).getJSONObject("catalog").getString("url")==target}),onClick={
            val record=JSONObject().put("catalog",c).put("selected",JSONArray(chosen.sorted())).toString()
            save(rows.filterNot{JSONObject(it).getJSONObject("catalog").getString("url")==target}+record){review=null}
        }){Text(tr("اعتماد الفهرس","Approve catalog"))}},dismissButton={TextButton(enabled=!busy,onClick={review=null}){Text(tr("إلغاء","Cancel"))}})
    }
    removing?.let{raw->
        AlertDialog(onDismissRequest={if(!busy)removing=null},title={Text(tr("حذف الفهرس؟","Remove catalog?"))},text={Text(JSONObject(raw).getJSONObject("catalog").getString("url"))},confirmButton={
            TextButton(enabled=ready&&!busy,onClick={save(rows.filterNot{it==raw}){removing=null}}){Text(tr("حذف","Remove"))}
        },dismissButton={TextButton(enabled=!busy,onClick={removing=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
