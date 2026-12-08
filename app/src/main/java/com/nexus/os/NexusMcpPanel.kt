package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun NexusMcpPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<String?>(null)}
    var tracked by remember{mutableStateOf<String?>(null)}
    suspend fun load(token:String){
        val response=managerRequest(token,"/mcp/registry")
        check(state.connected&&state.token==token)
        check(response.getString("schema")=="nexus-mcp-registry-v1")
        val providers=response.getJSONArray("providers")
        check(providers.length()==1)
        val provider=providers.getJSONObject(0)
        check(provider.getString("id")=="api-anything"&&provider.getJSONArray("actions").length()==2)
        data=provider
    }
    fun refresh(){
        if(!state.connected||busy)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{load(token)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){data=null;error=tr("تعذر قراءة سجل MCP. تحقق من نسخة السيرفر.","MCP registry unavailable. Check bridge version.")}
            finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){
        data=null;tracked=null;error=""
        if(state.connected)refresh()
    }
    LaunchedEffect(tracked,state.connected,state.token){
        val job=tracked?:return@LaunchedEffect
        if(!state.connected)return@LaunchedEffect
        val token=state.token
        // Observe only the owner-started job, at most 15 reads. No periodic MCP calls.
        try{
            repeat(15){
                delay(1000)
                if(!state.connected||state.token!=token)return@LaunchedEffect
                load(token)
                val actions=data?.getJSONArray("actions")?:return@repeat
                for(i in 0 until actions.length()){
                    val row=actions.getJSONObject(i).optJSONObject("last_job")
                    if(row!=null&&row.optString("id")==job&&row.optString("status") !in setOf("QUEUED","RUNNING","STOPPING")){
                        tracked=null
                        return@LaunchedEffect
                    }
                }
            }
            error=tr("انتهت متابعة المهمة؛ راجع سجل التنفيذ.","Job observation ended; check Jobs.")
        }catch(e:CancellationException){throw e}
        catch(_:Exception){data=null;error=tr("تعذر تأكيد نتيجة الفحص.","Could not confirm probe result.")}
        finally{if(tracked==job)tracked=null}
    }
    fun label(id:String)=when(id){
        "api_anything_check"->tr("فحص MCP وفهرس المواقع","MCP handshake and site catalog")
        else->tr("اختبار قراءة عامة (Hacker News)","Public read test (Hacker News)")
    }
    val provider=data
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ModuleHeading("mcp","Nexus MCP",tr("مزودو الأدوات الخارجية","External tool providers"),Icons.Outlined.Extension)
            Text(tr("اتصال محلي عند الطلب، بلا اتصال دائم أو تشغيل تلقائي.","On-demand local transport. No persistent connection or automatic launch."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("ربط Codex","Pair Codex"))}
            if(busy||tracked!=null)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            OutlinedButton(enabled=state.connected&&!busy&&tracked==null,onClick={refresh()}){Text(tr("تحديث الحالة","Refresh status"))}
            if(provider!=null){
                HorizontalDivider()
                Text("API Anything · "+provider.getString("version_pin"),style=MaterialTheme.typography.titleMedium)
                Text(if(provider.optString("runtime")=="VERSION_MATCHED")tr("الحزمة مطابقة للإصدار؛ لم يُختبر الاتصال الآن.","Pinned package found; handshake not tested now.")else tr("الحزمة غير متاحة أو إصدارها مختلف.","Package missing or version mismatch."),style=MaterialTheme.typography.bodySmall)
                Text("stdio · "+tr("قراءة فقط · المتصفح معطل","Read only · Browser disabled"),style=MaterialTheme.typography.labelMedium)
                Text(if(provider.optBoolean("chat_x_read"))tr("قراءات X من Codex مؤهلة حسب الإذن والإعدادات؛ لا ضمان للتوفر.","Codex X reads permission-eligible; availability not guaranteed.")else tr("قراءات X من Codex غير مفعلة أو الإذن محظور.","Codex X reads disabled or permission denied."),style=MaterialTheme.typography.bodySmall)
                if(provider.optBoolean("job_ledger_error"))Text(tr("سجل المهام غير متاح؛ بدء مهام جديدة محظور.","Job ledger unavailable; new jobs blocked."),color=MaterialTheme.colorScheme.error)
                val actions=provider.getJSONArray("actions")
                val active=(0 until actions.length()).any{actions.getJSONObject(it).optJSONObject("last_job")?.optString("status") in setOf("QUEUED","RUNNING","STOPPING")}
                for(i in 0 until actions.length()){
                    val action=actions.getJSONObject(i)
                    val id=action.getString("id")
                    if(id !in setOf("api_anything_check","api_anything_read"))continue
                    val allowed=action.getBoolean("allowed")
                    val last=action.optJSONObject("last_job")
                    HorizontalDivider()
                    Text(label(id),style=MaterialTheme.typography.titleSmall)
                    Text(if(allowed)tr("مؤهل بعد موافقتك","Eligible after approval")else tr("محظور في Guardian","Blocked by Guardian"),style=MaterialTheme.typography.labelSmall)
                    if(last==null)Text(tr("لا يوجد فحص مسجل","No recorded probe"),style=MaterialTheme.typography.bodySmall)
                    else{
                        TechnicalText(last.optString("status")+" · "+last.optLong("elapsed_ms")+" ms")
                        if(last.optLong("started")>0)Text(tr("آخر مهمة: ","Last job: ")+DateFormat.getDateTimeInstance().format(Date(last.optLong("started")*1000)),style=MaterialTheme.typography.labelSmall)
                        if(last.optBoolean("initialized"))Text(tr("تمت تهيئة MCP في آخر مهمة؛ ليس اتصالاً حياً.","MCP initialized in last job; not a live connection."),style=MaterialTheme.typography.bodySmall)
                        if(last.has("site_count"))Text(tr("عدد المواقع المرصودة: ","Observed sites: ")+last.getInt("site_count"),style=MaterialTheme.typography.bodySmall)
                        if(last.has("upstream_tools_count"))Text(tr("عدد أدوات المزود المرصودة: ","Observed upstream tools: ")+last.getInt("upstream_tools_count"),style=MaterialTheme.typography.bodySmall)
                        last.optJSONArray("sample_sites")?.let{sites->
                            Text((0 until sites.length()).joinToString(" · "){sites.getString(it)},style=MaterialTheme.typography.bodySmall)
                        }
                        if(last.optBoolean("public_read_verified"))Text(tr("نجحت قراءة Tier 1 العامة.","Public Tier 1 read verified."),style=MaterialTheme.typography.bodySmall)
                    }
                    Button(enabled=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy&&tracked==null&&!active&&allowed&&!provider.optBoolean("job_ledger_error")&&provider.optString("runtime")=="VERSION_MATCHED",onClick={pending=id}){Text(tr("تشغيل فحص","Run probe"))}
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick={open("guardian")}){Text("Guardian")}
                OutlinedButton(onClick={open("jobs")}){Text(tr("سجل التنفيذ","Jobs"))}
            }
        }
    }
    McpGatewayPanel(state,arabic,open)
    RemoteMcpPanel(state,arabic,open)
    pending?.let{id->
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("موافقة على فحص MCP","Approve MCP probe"))},text={
            Text(label(id)+"\n"+if(id=="api_anything_read")tr("سيُرسل طلب عام إلى Hacker News فقط.","A fixed public Hacker News request will be sent.")else tr("سيتم تشغيل مزود MCP وفحص الفهرس المحلي.","Start the MCP provider and inspect its local catalog."))
        },confirmButton={TextButton(enabled=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy&&tracked==null,onClick={
            pending=null;busy=true;error=""
            val token=state.token
            scope.launch{
                try{
                    val row=managerRequest(token,"/jobs/start",JSONObject().put("script",id).put("approved",true))
                    check(state.connected&&state.token==token&&row.getString("script")==id)
                    tracked=row.getString("id")
                    load(token)
                }catch(e:CancellationException){throw e}
                catch(_:Exception){data=null;error=tr("لم يتأكد بدء المهمة؛ راجع سجل التنفيذ قبل إعادة المحاولة.","Job start not confirmed; check Jobs before retrying.")}
                finally{busy=false}
            }
        }){Text(tr("موافق، تشغيل","Approve and run"))}},dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
