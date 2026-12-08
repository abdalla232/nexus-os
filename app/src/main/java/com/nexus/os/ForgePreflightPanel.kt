package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun ForgePreflightPanel(state:NexusChatState,arabic:Boolean,id:String,revision:Int){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val scope=rememberCoroutineScope()
    var result by remember(id,revision,state.token){mutableStateOf<JSONObject?>(null)}
    var error by remember(id,revision,state.token){mutableStateOf(false)}
    var busy by remember(id,revision,state.token){mutableStateOf(false)}
    val idle=state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!busy
    fun label(value:String)=when(value){
        "PLAN_REVIEW"->tr("إعداد الخطة","Prepare plan")
        "PROPOSE_EDIT"->tr("اقتراح تعديل ضمن العقد الحالي","Propose supported edit")
        "TEST_PREVIEW"->tr("مراجعة وتشغيل الاختبار","Review and run test")
        "BUILD_PREVIEW"->tr("مراجعة طلب البناء","Review build request")
        "REVIEW_DOCUMENT"->tr("مراجعة الوثيقة يدوياً","Review document manually")
        "REVIEW_TEST_FAILURE"->tr("مراجعة سبب فشل الاختبار","Review failed test")
        "MANUAL_REVIEW"->tr("مراجعة التغييرات يدوياً","Manual review")
        "BLOCKED"->tr("المرحلة التالية محجوبة","Next stage blocked")
        "CANDIDATE_SCOPE_OR_BASE"->tr("النطاق أو نسخة الأساس غير مطابقين","Candidate scope or base mismatch")
        "PLAN_EVIDENCE_MISMATCH"->tr("بصمة الخطة لا تطابق السجل","Plan evidence mismatch")
        "GUARDIAN_PAUSED_OR_UNAVAILABLE"->tr("Guardian موقوف أو غير متاح","Guardian paused or unavailable")
        "CHANGES_WITHOUT_PLAN"->tr("تغييرات دون خطة مسجلة","Changes without recorded plan")
        "STATIC_CONTRACT_OR_SOURCE_MISMATCH"->tr("المصدر خارج عقد التعديل المراجع","Source outside reviewed edit contract")
        "TEST_RESOURCES_OR_TOOLCHAIN"->tr("موارد أو أدوات الاختبار غير متاحة","Test resources or toolchain unavailable")
        "BUILD_BASE_NOT_PINNED"->tr("نسخة الأساس غير معتمدة للبناء من Forge","Base not pinned for Forge build")
        "BUILD_RESOURCES_OR_TOOLCHAIN"->tr("موارد أو أدوات البناء غير متاحة","Build resources or toolchain unavailable")
        else->value
    }
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)){
        Text(tr("Forge V2 · فحص الجاهزية","Forge V2 · Readiness check"),style=MaterialTheme.typography.titleSmall)
        OutlinedButton(enabled=idle,onClick={
            busy=true;result=null;error=false
            val token=state.token
            scope.launch{
                try{
                    val data=managerRequest(token,"/forge/preflight",JSONObject().put("id",id),25000)
                    check(data.getString("schema")=="nexus-forge-preflight-v1"&&data.getString("id")==id&&!data.getBoolean("execution_performed")&&data.getBoolean("approval_required"))
                    if(state.connected&&state.token==token)result=data
                }catch(e:CancellationException){throw e}
                catch(_:Exception){error=true}
                finally{busy=false}
            }
        }){Text(tr("فحص الآن","Inspect now"))}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error)Text(tr("تعذر الفحص؛ حدّث السجل قبل إعادة المحاولة.","Inspection unavailable; refresh before retry."),color=MaterialTheme.colorScheme.error)
        result?.let{data->
            Text(label(data.getString("next")),style=MaterialTheme.typography.bodyMedium)
            val blockers=data.getJSONArray("blockers")
            for(i in 0 until blockers.length())Text(label(blockers.getString(i)),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            val evidence=data.getJSONObject("evidence")
            TechnicalText("Base: "+data.getString("base").take(12))
            Text(tr("حالة المصدر: ","Source: ")+label(evidence.getString("status")),style=MaterialTheme.typography.bodySmall)
            Text(tr("تطابق أدلة الاختبار: ","Matching test evidence: ")+if(evidence.getBoolean("test_matches"))tr("نعم","Yes")else tr("لا","No"),style=MaterialTheme.typography.bodySmall)
            Text(tr("فحص لحظي فقط؛ لا يسمح بالبناء أو التثبيت، ويجب إعادة التحقق قبل التنفيذ.","Point-in-time inspection only; no build or install authorization. Revalidation required."),style=MaterialTheme.typography.labelSmall)
        }
    }
}
