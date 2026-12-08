package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun BridgeRecoveryPanel(state:NexusChatState,arabic:Boolean){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var data by remember(state.token){mutableStateOf<JSONObject?>(null)}
    var busy by remember(state.token){mutableStateOf(false)}
    var notice by remember(state.token){mutableStateOf("")}
    var pending by remember(state.token){mutableStateOf<String?>(null)}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!busy
    fun request(action:String="inspect",expected:String?=null){
        if(!idle)return
        busy=true;notice="";pending=null
        val token=state.token
        scope.launch{
            try{
                if(action=="capture"){
                    managerRequest(token,"/recovery/core/capture",JSONObject().put("expected",expected?:JSONObject.NULL).put("approved",true),10000)
                }else if(action=="goals"||action=="skills"){
                    check(expected!=null)
                    val reply=managerRequest(token,"/recovery/core/restore",JSONObject().put("section",action).put("expected",expected).put("approved",true),10000)
                    check(reply.getString("restored")==action&&!reply.getBoolean("automatic_execution"))
                }
                val reply=managerRequest(token,"/recovery/core",null,10000)
                check(reply.getString("schema")=="nexus-core-recovery-v2"&&!reply.getBoolean("automatic_restore"))
                if(state.connected&&state.token==token){
                    data=reply
                    if(action!="inspect")notice=tr("تم التحقق من النتيجة.","Result verified.")
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){if(state.token==token){data=null;notice=tr("لم تتأكد العملية؛ افحص السجل قبل إعادة المحاولة.","Operation unconfirmed; inspect before retry.")}}
            finally{busy=false}
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("Recovery V2 · بيانات Termux","Recovery V2 · Termux data"),style=MaterialTheme.typography.titleMedium)
            Text(tr("نسخة محلية غير مشفرة للأهداف والمهارات النصية فقط. لا تشمل مفاتيح أو أذونات أو تداولاً أو مهام مجدولة.","Local unencrypted backup of goals and text skills only. Excludes keys, permissions, trading and scheduled work."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled=idle,onClick={request()}){Text(tr("فحص النسخة","Inspect backup"))}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(notice.isNotEmpty())Text(notice,style=MaterialTheme.typography.bodySmall)
            data?.let{row->
                val exists=row.getBoolean("exists")
                val hash=if(exists)row.getString("sha256")else null
                val counts=row.getJSONObject("counts")
                val current=row.getJSONObject("current")
                Text(tr("الأهداف المحفوظة: ","Saved goals: ")+counts.getInt("goals")+" / "+tr("الحالية: ","current: ")+current.getInt("goals"))
                Text(tr("المهارات المحفوظة: ","Saved skills: ")+counts.getInt("skills")+" / "+tr("الحالية: ","current: ")+current.getInt("skills"))
                if(hash!=null)TechnicalText("SHA256: "+hash)
                OutlinedButton(enabled=idle,onClick={pending="capture"}){Text(if(exists)tr("استبدال النسخة","Replace backup")else tr("إنشاء نسخة","Create backup"))}
                for(section in listOf("goals","skills")){
                    OutlinedButton(enabled=idle&&row.getJSONObject("restorable").optBoolean(section),onClick={pending=section}){
                        Text(if(section=="goals")tr("استعادة الأهداف","Restore goals")else tr("استعادة المهارات","Restore skills"))
                    }
                }
                Text(tr("الاستعادة إلى قسم فارغ فقط؛ الأهداف غير المكتملة تعود موقوفة بمعرّفات جديدة. لا يتم تشغيل شيء تلقائياً.","Restore only into an empty section. Incomplete goals return paused with new IDs. Nothing runs automatically."),style=MaterialTheme.typography.bodySmall)
            }
        }
    }
    pending?.let{action->
        AlertDialog(onDismissRequest={pending=null},title={Text(tr("تأكيد العملية","Confirm operation"))},
            text={Text(if(action=="capture")tr("حفظ نسخة محلية واحدة؛ ستستبدل النسخة السابقة إن وجدت.","Save one local snapshot, replacing the previous snapshot if present.")else tr("استعادة القسم المحدد دون تشغيل المهام أو المهارات.","Restore the selected empty section without running tasks or skills."))},
            confirmButton={TextButton(enabled=idle,onClick={
                val row=data
                if(row!=null)request(action,if(row.getBoolean("exists"))row.getString("sha256")else null)
            }){Text(tr("تأكيد","Confirm"))}},
            dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
