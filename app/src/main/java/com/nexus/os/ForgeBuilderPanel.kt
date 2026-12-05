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

private suspend fun builderRequest(token:String,action:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
    check(action in listOf("preview","run","status"))
    val c=URL("http://127.0.0.1:18765/forge/build/"+action).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000
        c.readTimeout=if(action=="run") 1080000 else 15000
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
internal fun ForgeBuilderPanel(state:NexusChatState,arabic:Boolean,id:String,onChange:()->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val scope=rememberCoroutineScope()
    var busy by remember(id){mutableStateOf(false)}
    var error by remember(id){mutableStateOf("")}
    var preview by remember(id){mutableStateOf<JSONObject?>(null)}
    var status by remember(id){mutableStateOf<JSONObject?>(null)}
    var pollError by remember(id){mutableStateOf(false)}
    var showLog by remember(id){mutableStateOf(false)}
    LaunchedEffect(id,state.connected,state.token){
        status=null;pollError=false
        if(!state.connected)return@LaunchedEffect
        while(true){
            try{
                val result=builderRequest(state.token,"status",JSONObject().put("id",id))
                check(result.getString("id")==id);status=result;pollError=false
            }catch(e:CancellationException){throw e}
            catch(e:Exception){pollError=true}
            delay(2000)
        }
    }
    fun request(action:String,p:JSONObject?=null){
        if(busy||!state.connected||state.busy||state.agentBusy)return
        busy=true;error=""
        val token=state.token
        val body=JSONObject().put("id",id)
        if(p!=null)body.put("source_sha256",p.getString("source_sha256")).put("base",p.getString("base")).put("approved",true)
        scope.launch{
            try{
                val result=builderRequest(token,action,body);check(result.getString("id")==id)
                if(action=="preview")preview=result else{preview=null;status=result;showLog=true}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=(e.message?:"Builder unavailable")+" · "+tr("تحقق من السجل قبل إعادة المحاولة.","Check history before retry.")}
            finally{busy=false}
        }
    }
    val running=status?.optBoolean("active")==true
    val stage=status?.optString("stage").orEmpty()
    Button(onClick={request("preview")},enabled=!busy&&!running&&!pollError&&state.connected&&!state.busy&&!state.agentBusy,
        modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){Text(tr("بناء APK تجريبي","Build lab APK"))}
    if(busy||running)LinearProgressIndicator(Modifier.fillMaxWidth())
    if(pollError)Text(tr("تعذّر تحديث الحالة؛ قد يستمر البناء.","Status unavailable; build may continue."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelSmall)
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    if(stage.isNotBlank()&&stage!="IDLE"){
        Text(when(stage){
            "PREPARING"->tr("تجهيز نسخة البناء","Preparing checkout")
            "BUILDING"->tr("تجميع Android","Building Android")
            "VERIFYING"->tr("التحقق من APK والتوقيع","Verifying APK")
            "APK_BUILT_SIGNATURE_VERIFIED"->tr("نجح البناء والتوقيع","APK built and verified")
            else->tr("توقف البناء أو التحقق","Build or verification stopped")
        },style=MaterialTheme.typography.titleSmall)
        status?.let{r->
            Text(tr("المدة: ","Elapsed: ")+(r.optLong("elapsed_ms")/1000)+" s",style=MaterialTheme.typography.labelMedium)
            if(!r.isNull("available_mib"))Text(tr("ذاكرة متاحة: ","Available RAM: ")+r.optLong("available_mib")+" MiB",style=MaterialTheme.typography.labelMedium)
            TextButton(onClick={showLog=!showLog}){Text(if(showLog)tr("إخفاء السجل","Hide log") else tr("عرض سجل المراحل","Show stage log"))}
            if(showLog){
                val lines=r.optJSONArray("tasks")
                if(lines!=null)for(i in 0 until lines.length())TechnicalText(lines.getString(i))
                if(r.has("release_id"))TechnicalText("Release: "+r.getString("release_id"))
                if(r.has("apk_sha256"))TechnicalText("SHA256: "+r.getString("apk_sha256"))
                Text(tr("السجل الكامل محفوظ محلياً في مجلد release-candidates الخاص بالإصدار.","Full log stored locally in the release-candidates directory."),style=MaterialTheme.typography.labelSmall)
            }
            if(!running)OutlinedButton(onClick=onChange,modifier=Modifier.fillMaxWidth()){Text(tr("تحديث سجل الإصدارات","Refresh release history"))}
        }
    }
    preview?.let{p->
        ForgeReviewDialog(title=tr("الموافقة على البناء التجريبي","Approve lab build"),close={if(!busy)preview=null},footer={
            Button(enabled=!busy&&!running&&!pollError,onClick={preview=null;request("run",p)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
                Text(tr("ابدأ البناء","Start build"))
            }
        }){
            Text(tr("بناء نسخة اختبار من الأساس المراجع فقط. إصدار APK أقدم من التطبيق الحالي؛ لا تثبّته ولا تحذف التطبيق.","Build only the reviewed baseline. APK is older than the installed app; do not install or uninstall."))
            TechnicalText("Version code: "+p.getInt("version_code"))
            TechnicalText("SHA256: "+p.getString("source_sha256"))
            Text(tr("يتطلب 1536 MiB ذاكرة متاحة و3 GiB مساحة. أوقف أي بناء يدوي آخر.","Requires 1536 MiB available RAM and 3 GiB disk. Stop other manual builds."))
        }
    }
}
