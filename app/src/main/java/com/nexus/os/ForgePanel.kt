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

private suspend fun forgeInventory(token:String):JSONObject=withContext(Dispatchers.IO){
    val c=URL("http://127.0.0.1:18765/forge").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=5000
        c.setRequestProperty("Authorization","Bearer "+token)
        check(c.responseCode==200){"Forge HTTP "+c.responseCode}
        JSONObject(c.inputStream.bufferedReader().use{it.readText()})
    }finally{c.disconnect()}
}

@Composable
internal fun ForgePanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    var result by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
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
            Text(tr("مساحة مرشحات تطوير منفصلة. إنشاء ومراجعة النسخ من Termux يدوياً. لا تحديث تلقائي.",
                "Separate development candidates. Prepare and review manually in Termux. No automatic updates."))
            Text(tr("النطاق الأولي: ملاحظات التطوير وتنسيق المحادثة. لا صلاحية لتعديل Guardian أو Recovery ضمن النطاق.",
                "Initial scope: development notes and chat presentation. Guardian and Recovery are out of scope."))
            Text(tr("الفصل هنا فصل ملفات Git، وليس عزلاً لصلاحيات Android.","Git workspace separation, not Android permission isolation."),style=MaterialTheme.typography.bodySmall)
            if(!state.connected)Button(onClick={open("ai")}){Text(tr("ربط الوكيل","Pair agent"))}
            else OutlinedButton(onClick={refresh++},modifier=Modifier.fillMaxWidth()){Text(tr("تحديث المرشحات","Refresh candidates"))}
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(state.connected&&result==null&&error.isBlank())LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    result?.optJSONArray("candidates")?.let{rows->
        Card(Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(tr("مرشحات التطوير","Development candidates"),style=MaterialTheme.typography.titleLarge)
                if(rows.length()==0)Text(tr("لا يوجد مرشح بعد","No candidate yet"))
                for(i in 0 until minOf(rows.length(),12)){
                    val row=rows.getJSONObject(i)
                    HorizontalDivider()
                    TechnicalText(row.optString("id")+" · "+row.optString("scope"),style=MaterialTheme.typography.titleSmall)
                    TechnicalText(row.optString("status"))
                    TechnicalText("Base: "+row.optString("base").take(12))
                    Text(tr("آخر حالة مسجلة، وليست فحصاً حياً للتعديلات.","Last recorded state, not a live diff check."),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
