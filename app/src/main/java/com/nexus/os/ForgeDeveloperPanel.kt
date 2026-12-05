package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL

private suspend fun developerRequest(token:String,action:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
    check(action in listOf("preview","propose","apply"))
    val c=URL("http://127.0.0.1:18765/forge/developer/"+action).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=260000
        c.requestMethod="POST";c.doOutput=true
        c.setRequestProperty("Authorization","Bearer "+token)
        c.setRequestProperty("Content-Type","application/json")
        val bytes=body.toString().toByteArray(Charsets.UTF_8)
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use{it.write(bytes)}
        val code=c.responseCode
        val out=ByteArrayOutputStream()
        (if(code==200)c.inputStream else c.errorStream)?.use{input->
            val buf=ByteArray(4096)
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=256*1024);out.write(buf,0,n)}
        }
        val result=JSONObject(out.toString("UTF-8"))
        check(code==200){"Forge HTTP "+code+" · "+result.optString("error").take(160)}
        result
    }finally{c.disconnect()}
}

@Composable
internal fun ForgeDeveloperPanel(state:NexusChatState,arabic:Boolean,id:String,scopeName:String,reviewStatus:String,planStatus:String,onChange:()->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val scope=rememberCoroutineScope()
    var busy by remember(id){mutableStateOf(false)}
    var error by remember(id){mutableStateOf("")}
    var proposal by remember(id){mutableStateOf<JSONObject?>(null)}
    var applied by remember(id){mutableStateOf("")}
    fun request(action:String,digest:String?=null){
        if(busy||!state.connected||state.busy||state.agentBusy)return
        busy=true;error=""
        val token=state.token
        val body=JSONObject().put("id",id)
        if(digest!=null)body.put("approval_sha256",digest).put("approved",true)
        scope.launch{
            try{
                val result=developerRequest(token,action,body)
                check(result.getString("id")==id)
                if(action=="apply"){proposal=null;applied=result.getString("status")}
                else proposal=result
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e.message?:"Developer unavailable")+" · "+tr("راجع السجل قبل إعادة الطلب.","Refresh before retry.")}
            finally{busy=false}
        }
    }
    if(planStatus=="PLAN_READY"&&reviewStatus in listOf("PREPARED","NO_CHANGES")&&applied.isBlank()){
        Button(onClick={request("preview")},enabled=!busy&&state.connected&&!state.busy&&!state.agentBusy,modifier=Modifier.fillMaxWidth()){
            Text(if(scopeName=="docs")tr("معاينة مسودة الوثائق","Preview document draft") else tr("معاينة التعديل المدعوم","Preview supported edit"))
        }
    }
    if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text(tr("معالجة الطلب…","Processing…"),style=MaterialTheme.typography.bodySmall)}
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    if(applied.isNotBlank()){
        TechnicalText(applied)
        OutlinedButton(onClick=onChange,modifier=Modifier.fillMaxWidth()){Text(tr("تحديث حالة المرشح","Refresh candidate"))}
    }
    proposal?.let{p->
        val docs=p.getString("mode")=="DOCUMENT_DRAFT"
        val verified=p.optString("status")=="STATIC_CONTRACT_MATCH"
        ForgeReviewDialog(
            title=if(docs)tr("معاينة مسودة التصميم","Design draft preview") else tr("مراجعة تعديل Kotlin","Review Kotlin edit"),
            close={if(!busy)proposal=null},
            footer={
                if(!docs&&!verified)Button(enabled=!busy,onClick={request("propose",p.getString("approval_sha256"))},modifier=Modifier.fillMaxWidth()){
                    Text(tr("اطلب اقتراح Codex","Request Codex proposal"))
                } else Button(enabled=!busy,onClick={request("apply",p.getString("approval_sha256"))},modifier=Modifier.fillMaxWidth()){
                    Text(tr("موافقة وتطبيق داخل المرشح","Approve candidate write"))
                }
            }
        ){
            Text(p.getString("task"),style=MaterialTheme.typography.titleSmall)
            TechnicalText(p.getString("target"))
            Text(if(docs)tr("حفظ الخطة كوثيقة تصميم فقط؛ لا تنفيذ للميزات.","Save the plan as a design draft only; no feature implementation.")
                else if(verified)tr("اجتاز الاقتراح العقد الثابت؛ لم يُجمّع أو يُختبر بعد.","Static contract matched; not compiled or tested.")
                else tr("هذا العقد يدعم تعديل ChatPresentation المحدد فقط. سيُرسل وصف المهمة وملف Kotlin إلى Codex بعد الموافقة.","Only the reviewed ChatPresentation edit is supported. Approval sends the task and Kotlin file to Codex."))
            ForgeDiff(p.getString("diff"))
            TechnicalText("SHA256: "+p.getString("source_sha256"))
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }
    }
}
