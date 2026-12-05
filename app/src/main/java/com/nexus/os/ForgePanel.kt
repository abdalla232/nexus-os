package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.ByteArrayOutputStream

private suspend fun forgeInventory(token:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/forge/dashboard").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=5000
        c.setRequestProperty("Authorization","Bearer "+token)
        check(c.responseCode==200){"Forge HTTP "+c.responseCode}
        val out=ByteArrayOutputStream()
        c.inputStream.use{input->
            val buf=ByteArray(4096)
            while(true){
                val n=input.read(buf);if(n<0)break
                check(out.size()+n<=65536){"Dashboard too large"}
                out.write(buf,0,n)
            }
        }
        JSONObject(out.toString("UTF-8")).also{
            check(it.getInt("schema")==1 && it.getString("mode")=="recorded-read-only")
            for(key in listOf("candidates","releases","snapshots"))check(it.getJSONArray(key).length()<=12)
        }
    }finally{c.disconnect()}
}
@Composable
private fun ForgeStage(label:String,status:String,arabic:Boolean){
    val color=when(status){
        "KOTLIN_TESTED","APK_BUILT_SIGNATURE_VERIFIED","APK_SNAPSHOT_VERIFIED","PLAN_READY","DOCUMENT_APPLIED"->MaterialTheme.colorScheme.primary
        "OUT_OF_SCOPE","PREPARE_FAILED","COMPILE_FAILED","CONTRACT_FAILED","BUILD_OR_VERIFICATION_FAILED","SNAPSHOT_FAILED","EVIDENCE_MISMATCH"->MaterialTheme.colorScheme.error
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
        if(status=="NOT_RECORDED")Text(if(arabic)"غير مسجّل" else "Not recorded",color=color,style=MaterialTheme.typography.labelSmall)
        else Text(status,Modifier.weight(1.4f),color=color,style=MaterialTheme.typography.labelSmall)
    }
}
@Composable
internal fun ForgePanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    var result by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    var selected by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(state.connected,state.token,refresh){
        result=null;error=""
        if(!state.connected)return@LaunchedEffect
        try{result=forgeInventory(state.token)}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message?:"Forge unavailable"}
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("Nexus Forge",style=MaterialTheme.typography.headlineSmall)
            Text(tr("مركز التطوير · V0.15","Development dashboard · V0.15"))
            Text(tr("يعرض الأدلة المسجّلة للتطوير والاختبار والبناء والاستعادة. لا يعيد التحقق منها حياً ولا يشغّل عمليات التطوير بعد.",
                "Displays recorded development, test, build and recovery evidence. No live verification or execution yet."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            else OutlinedButton(onClick={refresh++},modifier=Modifier.fillMaxWidth()){Text(tr("تحديث السجل","Refresh dashboard"))}
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(state.connected&&result==null&&error.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
            result?.let{r->
                Text(tr("المرشحات: ","Candidates: ")+r.getJSONArray("candidates").length())
                Text(tr("البناء: ","Build records: ")+r.getJSONArray("releases").length())
                Text(tr("الاستعادة: ","Recovery records: ")+r.getJSONArray("snapshots").length())
                if(r.optBoolean("truncated")||r.optInt("invalid_records")>0)
                    Text(tr("السجل جزئي أو يحتوي سجلات غير صالحة.","Partial history or invalid records."),color=MaterialTheme.colorScheme.error)
            }
        }
    }
    result?.let{r->
        val candidates=r.getJSONArray("candidates")
        val releases=r.getJSONArray("releases")
        val snapshots=r.getJSONArray("snapshots")
        Text(tr("المرشحات","Candidates"),style=MaterialTheme.typography.titleLarge)
        if(candidates.length()==0)Text(tr("لا يوجد مرشح مسجّل","No recorded candidates"))
        for(i in 0 until candidates.length()){
            val row=candidates.getJSONObject(i);val id=row.getString("id")
            Card(Modifier.fillMaxWidth()){
                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    TechnicalText(id+" · "+row.getString("scope"),style=MaterialTheme.typography.titleSmall)
                    ForgeStage(tr("المراجعة","Review"),row.getString("status"),arabic)
                    OutlinedButton(onClick={selected=if(selected==id)null else id},modifier=Modifier.fillMaxWidth()){
                        Text(if(selected==id)tr("إخفاء التفاصيل","Hide details") else tr("عرض مراحل التطوير","Show pipeline"))
                    }
                    if(selected==id){
                        TechnicalText("Base: "+row.getString("base"))
                        ForgeStage(tr("التخطيط","Planning"),row.getString("plan"),arabic)
                        ForgeStage(tr("تطبيق الكود","Code applied"),row.getString("developer"),arabic)
                        ForgeStage(tr("الاختبار","Test"),row.getString("test"),arabic)
                        if(!row.isNull("test_ms"))TechnicalText("Test: "+row.getLong("test_ms")+" ms")
                        if(!row.isNull("source_digest"))TechnicalText("Source SHA256: "+row.getString("source_digest")+"…")
                        for(j in 0 until releases.length()){
                            val rel=releases.getJSONObject(j)
                            if(rel.getString("candidate")!=id)continue
                            HorizontalDivider()
                            TechnicalText(rel.getString("id"))
                            ForgeStage(tr("البناء","Build"),rel.getString("status"),arabic)
                            if(!rel.isNull("build_ms"))TechnicalText("Build: "+rel.getLong("build_ms")+" ms")
                            if(!rel.isNull("apk_digest"))TechnicalText("APK SHA256: "+rel.getString("apk_digest")+"…")
                            for(k in 0 until snapshots.length()){
                                val snap=snapshots.getJSONObject(k)
                                if(snap.getString("release")!=rel.getString("id"))continue
                                ForgeStage(tr("حفظ APK","APK snapshot"),snap.getString("status"),arabic)
                                Text(tr("استعادة APK الفعلية غير مختبرة.","APK rollback not tested."),style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        Text(tr("سجل الإصدارات","Release history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until releases.length()){
            val row=releases.getJSONObject(i)
            Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                TechnicalText(row.getString("id"));ForgeStage(tr("البناء","Build"),row.getString("status"),arabic)
                if(!row.isNull("build_ms"))TechnicalText("Build: "+row.getLong("build_ms")+" ms")
            }}
        }
        Text(tr("سجل الاستعادة","Recovery history"),style=MaterialTheme.typography.titleLarge)
        for(i in 0 until snapshots.length()){
            val row=snapshots.getJSONObject(i)
            Card(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                TechnicalText(row.getString("id"));ForgeStage(tr("حفظ APK","APK snapshot"),row.getString("status"),arabic)
            }}
        }
    }
}
