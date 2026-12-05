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

private suspend fun plannerRequest(token:String,action:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
    check(action in listOf("preview","read","generate"))
    val c=URL("http://127.0.0.1:18765/forge/plan/"+action).openConnection(Proxy.NO_PROXY) as HttpURLConnection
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
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=128*1024);out.write(buf,0,n)}
        }
        val result=JSONObject(out.toString("UTF-8"))
        check(code==200){"Forge HTTP "+code+" · "+result.optString("error").take(160)}
        result
    }finally{c.disconnect()}
}

@Composable
internal fun ForgePlannerPanel(state:NexusChatState,arabic:Boolean,id:String,reviewStatus:String,planStatus:String,onChange:()->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val scope=rememberCoroutineScope()
    var busy by remember(id){mutableStateOf(false)}
    var error by remember(id){mutableStateOf("")}
    var preview by remember(id){mutableStateOf<JSONObject?>(null)}
    var plan by remember(id){mutableStateOf<JSONObject?>(null)}
    fun request(action:String,digest:String?=null){
        if(busy||!state.connected)return
        busy=true;error=""
        val token=state.token
        val body=JSONObject().put("id",id)
        if(digest!=null)body.put("prompt_sha256",digest).put("approved",true)
        scope.launch{
            try{
                val result=plannerRequest(token,action,body)
                check(result.getString("id")==id)
                if(action=="preview")preview=result else {plan=result;if(action=="generate")onChange()}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Planner unavailable"}
            finally{busy=false}
        }
    }
    if(planStatus=="NOT_RECORDED" && reviewStatus in listOf("PREPARED","NO_CHANGES")){
        OutlinedButton(onClick={request("preview")},enabled=!busy&&!state.busy&&!state.agentBusy&&state.connected,modifier=Modifier.fillMaxWidth()){
            Text(tr("تحليل المهمة والتخطيط","Analyze and plan"))
        }
    }
    if(planStatus in listOf("PLAN_READY","DOCUMENT_APPLIED")){
        OutlinedButton(onClick={request("read")},enabled=!busy&&state.connected,modifier=Modifier.fillMaxWidth()){
            Text(tr("عرض الخطة","View plan"))
        }
    }
    if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text(tr("جاري معالجة الطلب… لا تغلق التطبيق. ","Processing request… keep the app open. "),style=MaterialTheme.typography.bodySmall)}
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    preview?.let{p->
        AlertDialog(onDismissRequest={preview=null},title={Text(tr("مراجعة طلب التخطيط","Review planning request"))},
            text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(p.getString("task"));TechnicalText(p.getString("scope"));TechnicalText("Base: "+p.getString("base").take(12))
                val files=p.getJSONArray("files")
                for(i in 0 until files.length())TechnicalText(files.getString(i))
                Text(tr("سيتم إرسال وصف المهمة والنطاق والنسخة المرجعية إلى Codex باستخدام حساب Forge. لا ترسل أسراراً. لن يتم تعديل الكود.","Task, scope and base will be sent to Codex using the Forge profile. Do not send secrets. No code changes."))
            }},
            confirmButton={TextButton(enabled=!busy&&!state.busy&&!state.agentBusy&&state.connected,onClick={
                val digest=p.getString("prompt_sha256");preview=null;request("generate",digest)
            }){Text(tr("إنشاء الخطة","Generate plan"))}},
            dismissButton={TextButton(onClick={preview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    plan?.let{p->
        AlertDialog(onDismissRequest={plan=null},title={Text(tr("خطة Forge للمراجعة","Forge plan for review"))},
            text={Column(Modifier.heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                ConversationText(p.getString("plan"))
                TechnicalText("SHA256: "+p.getString("sha256"))
                Text(tr("خطة مقترحة فقط؛ لا اعتماد للتنفيذ ولا تعديل للملفات.","Proposal only; no execution approval or file edits."),style=MaterialTheme.typography.bodySmall)
            }},
            confirmButton={TextButton(onClick={plan=null}){Text(tr("إغلاق","Close"))}})
    }
}
