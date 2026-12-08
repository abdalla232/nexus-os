package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun AgentPolicyPanel(state:NexusChatState,arabic:Boolean){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var data by remember(state.token){mutableStateOf<JSONObject?>(null)}
    var busy by remember(state.token){mutableStateOf(false)}
    var error by remember(state.token){mutableStateOf(false)}
    var pending by remember(state.token){mutableStateOf<Pair<String,Boolean>?>(null)}
    val rules=listOf("core_model_read" to tr("قراءة Core عبر Codex","Core reads via Codex"),
        "local_core_read" to tr("استعلامات Core المحلية","Local Core reads"),
        "local_skill_run" to tr("تشغيل مهارة نصية من المحادثة","Chat text-skill execution"))
    fun reason(code:String)=when(code){
        "ELIGIBLE"->tr("متاح ضمن الشروط الحالية","Eligible under current conditions")
        "POLICY_UNAVAILABLE"->tr("سجل السياسة غير متاح","Policy storage unavailable")
        "FEATURE_DISABLED"->tr("الميزة غير مفعلة في السيرفر","Feature disabled on bridge")
        "GUARDIAN_UNAVAILABLE"->tr("Guardian غير متاح","Guardian unavailable")
        "GUARDIAN_PAUSED"->tr("Guardian موقوف","Guardian paused")
        "RULE_DISABLED"->tr("الإذن معطل","Permission disabled")
        "RESOURCE_DENIED"->tr("الموارد غير كافية","Resource admission denied")
        "RUNTIME_DISABLED"->tr("محرك المهارات غير متاح","Skill runtime disabled")
        else->code
    }
    fun request(body:JSONObject?=null){
        if(!state.connected||busy)return
        busy=true;error=false
        val token=state.token
        scope.launch{
            try{
                val reply=managerRequest(token,"/guardian/agent-policy",body,10000)
                check(reply.getString("schema")=="nexus-agent-policy-v1"&&!reply.getBoolean("authorization"))
                if(state.connected&&state.token==token)data=reply
            }catch(e:CancellationException){throw e}
            catch(_:Exception){if(state.token==token){error=true;data=null}}
            finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){data=null;pending=null;if(state.connected)request()}
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("Guardian V2 · صلاحيات الوكيل","Guardian V2 · Agent capabilities"),style=MaterialTheme.typography.titleMedium)
            Text(tr("قيود إضافية لمسارات Core داخل المحادثة. لا تمنح صلاحيات جديدة ولا تغيّر أذونات التداول أو لوحة المهارات.","Additional restrictions for Core chat routes. No new authority or changes to trading or the Skills panel."),style=MaterialTheme.typography.bodySmall)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error)Text(tr("لم يتأكد الطلب؛ حدّث الحالة.","Request unconfirmed; refresh status."),color=MaterialTheme.colorScheme.error)
            val snapshot=data
            if(snapshot!=null){
                val rows=snapshot.getJSONObject("capabilities")
                for((id,title) in rules){
                    val row=rows.getJSONObject(id)
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(title)
                            Text(reason(row.getString("reason")),style=MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked=row.getBoolean("enabled"),enabled=snapshot.getBoolean("ready")&&state.connected&&!state.busy&&!state.agentBusy&&!busy,onCheckedChange={pending=id to it})
                    }
                }
                snapshot.optJSONObject("last_change")?.let{change->
                    Text(tr("آخر تعديل: ","Last change: ")+(rules.find{it.first==change.optString("capability")}?.second?:change.optString("capability"))+" · "+if(change.optBoolean("enabled"))tr("تفعيل","Enabled")else tr("تعطيل","Disabled"),style=MaterialTheme.typography.labelSmall)
                }
            }
            OutlinedButton(enabled=state.connected&&!busy,onClick={request()}){Text(tr("تحديث الصلاحيات","Refresh capabilities"))}
        }
    }
    pending?.let{(id,enabled)->
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("تأكيد تعديل الإذن","Confirm permission change"))},
            text={Text(tr("يسري التعديل على الطلبات الجديدة ويمسح الموافقات المعلقة؛ لا يوقف مهمة بدأت بالفعل.","Applies to new requests and clears pending approvals; does not stop already admitted work."))},
            confirmButton={TextButton(onClick={
                val revision=data?.optLong("revision",-1)?:-1L
                pending=null
                if(revision>=0)request(JSONObject().put("capability",id).put("enabled",enabled).put("revision",revision).put("approved",true))
            }){Text(tr("تأكيد","Confirm"))}},
            dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
