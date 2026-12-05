package com.nexus.os

import androidx.compose.foundation.layout.*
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

private suspend fun testRequest(token:String,action:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
    check(action in listOf("preview","run"))
    val c=URL("http://127.0.0.1:18765/forge/test/"+action).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=180000
        c.requestMethod="POST";c.doOutput=true
        c.setRequestProperty("Authorization","Bearer "+token)
        c.setRequestProperty("Content-Type","application/json")
        val bytes=body.toString().toByteArray(Charsets.UTF_8)
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use{it.write(bytes)}
        val code=c.responseCode
        val out=ByteArrayOutputStream()
        (if(code==200)c.inputStream else c.errorStream)?.use{input->
            val buf=ByteArray(1024)
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=16384);out.write(buf,0,n)}
        }
        val result=JSONObject(out.toString("UTF-8"))
        check(code==200){"Forge HTTP "+code+" · "+result.optString("error").take(160)}
        result
    }finally{c.disconnect()}
}

@Composable
internal fun ForgeTesterPanel(state:NexusChatState,arabic:Boolean,id:String,onChange:()->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val scope=rememberCoroutineScope()
    var busy by remember(id){mutableStateOf(false)}
    var error by remember(id){mutableStateOf("")}
    var preview by remember(id){mutableStateOf<JSONObject?>(null)}
    var outcome by remember(id){mutableStateOf<JSONObject?>(null)}
    fun request(action:String,digest:String?=null){
        if(busy||!state.connected||state.busy||state.agentBusy)return
        busy=true;error=""
        val token=state.token
        val body=JSONObject().put("id",id)
        if(digest!=null)body.put("source_sha256",digest).put("approved",true)
        scope.launch{
            try{
                val result=testRequest(token,action,body)
                check(result.getString("id")==id)
                if(action=="preview")preview=result else {preview=null;outcome=result}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e.message?:"Test unavailable")+" · "+tr("راجع السجل قبل إعادة الطلب.","Refresh before retry.")}
            finally{busy=false}
        }
    }
    Button(onClick={request("preview")},enabled=!busy&&state.connected&&!state.busy&&!state.agentBusy,modifier=Modifier.fillMaxWidth()){
        Text(tr("اختبار Kotlin","Run Kotlin tests"))
    }
    if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text(tr("الاختبار أو التحقق جارٍ…","Checking or testing…"),style=MaterialTheme.typography.bodySmall)}
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    preview?.let{p->
        ForgeReviewDialog(title=tr("موافقة على الاختبار","Approve test"),close={if(!busy)preview=null},footer={
            Button(enabled=!busy,onClick={request("run",p.getString("source_sha256"))},modifier=Modifier.fillMaxWidth()){
                Text(tr("تشغيل 23 اختباراً","Run 23 tests"))
            }
        }){
            TechnicalText(p.getString("target"))
            TechnicalText("SHA256: "+p.getString("source_sha256"))
            Text(tr("تجميع ملف Kotlin المراجع فقط وتشغيل اختبارات JVM الثابتة. لا بناء APK ولا تثبيت.","Compile only the reviewed Kotlin file and run the fixed JVM contract. No APK build or install."))
            Text(tr("يتطلب 1 GiB ذاكرة متاحة على الأقل. أغلق الأعمال الثقيلة الأخرى.","Requires at least 1 GiB available RAM. Close other heavy jobs."))
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }
    }
    outcome?.let{r->
        val passed=r.getString("status")=="KOTLIN_TESTED"
        ForgeReviewDialog(title=tr("نتيجة Forge Tester","Forge Tester result"),close={outcome=null;onChange()},footer={
            Button(onClick={outcome=null;onChange()},modifier=Modifier.fillMaxWidth()){Text(tr("تم","Done"))}
        }){
            Text(if(passed)"23 / 23" else tr("لم يجتز الاختبار","Test did not pass"),style=MaterialTheme.typography.headlineLarge,
                color=if(passed)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            TechnicalText(r.getString("status"))
            Text(tr("المدة: ","Duration: ")+r.getLong("duration_ms")+" ms")
            TechnicalText(r.getString("compiler"))
            TechnicalText("SHA256: "+r.getString("source_sha256"))
            Text(tr("بناء Android الكامل واختبار الجهاز لم يُنفذا.","Full Android build and device QA not performed."))
        }
    }
}
