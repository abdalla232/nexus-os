package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable internal fun ShrineLivePanel(bridge:NexusChatState,arabic:Boolean,initialMint:String="",openAi:(String)->Boolean){
    fun tr(a:String,b:String)=if(arabic)a else b
    var first by rememberSaveable(initialMint){mutableStateOf(initialMint)}
    var second by rememberSaveable{mutableStateOf("")}
    var frame by rememberSaveable{mutableStateOf(1)}
    var snapshot by remember(bridge.token){mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val active=snapshot?.optBoolean("active")==true
    val enabled=snapshot?.optBoolean("enabled")==true
    suspend fun refresh(){
        snapshot=marketBridgeRequest(bridge.token,"shrine/status",JSONObject().put("frame",frame))
        error=""
    }
    LaunchedEffect(bridge.connected,bridge.token,frame){
        if(!bridge.connected)return@LaunchedEffect
        while(true){
            if(!busy)try{refresh()}catch(e:CancellationException){throw e}
            catch(e:Exception){error=if(e is GmgnFailure)e.code else gmgnMessage(e,arabic);snapshot=null}
            delay(1000)
        }
    }
    fun request(action:String,body:JSONObject){
        if(busy||!bridge.connected)return
        busy=true
        scope.launch{
            try{snapshot=marketBridgeRequest(bridge.token,"shrine/"+action,body);error=""}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=if(e is GmgnFailure)e.code else gmgnMessage(e,arabic)}
            finally{busy=false}
        }
    }
    ElevatedCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Shrine Live",style=MaterialTheme.typography.headlineSmall)
            Text(tr("رصد مستقل · قراءة فقط · 15 دقيقة","Independent observation · read only · 15 minutes"),style=MaterialTheme.typography.labelMedium)
            Text(tr("الحالة: ","State: ")+(snapshot?.optString("stream_state")?:tr("غير متصل","Offline")))
            snapshot?.optString("failure")?.takeIf{it.isNotBlank()&&it!="null"}?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(snapshot!=null&&!enabled)Text(tr("حدّث الجسر وشغّل Shrine من أمر التشغيل الجديد","Update bridge and enable Shrine in launcher"))
            OutlinedTextField(first,{first=it.trim().take(44)},label={Text(tr("عقد العملة الأولى","First mint"))},singleLine=true,enabled=!active&&!busy,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(second,{second=it.trim().take(44)},label={Text(tr("العملة الثانية (اختياري)","Second mint (optional)"))},singleLine=true,enabled=!active&&!busy,modifier=Modifier.fillMaxWidth())
            val mints=listOf(first,second).filter{it.isNotBlank()}
            Button(onClick={request("start",JSONObject().put("mints",JSONArray(mints)).put("approved",true))},
                enabled=bridge.connected&&enabled&&!active&&!busy&&validSolanaMint(first)&&mints.distinct().size==mints.size&&mints.all{validSolanaMint(it)},modifier=Modifier.fillMaxWidth()){
                Text(tr("بدء الرصد فقط","Start observation only"))
            }
            OutlinedButton(onClick={request("stop",JSONObject())},enabled=bridge.connected&&active&&!busy,modifier=Modifier.fillMaxWidth()){Text(tr("إيقاف الرصد","Stop observation"))}
            Text(tr("الصفقات المسجلة: ","Recorded trades: ")+(snapshot?.optInt("accepted")?:0)+" · "+tr("المتبقي: ","Remaining: ")+(snapshot?.optInt("remaining_seconds")?:0)+"s")
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf(1,5,15,30).forEach{f->FilterChip(frame==f,{frame=f},{Text("${f}s")})}}
        }
    }
    val monitors=snapshot?.optJSONArray("monitors")
    for(i in 0 until (monitors?.length()?:0)){
        val monitor=monitors?.optJSONObject(i)?:continue
        val mint=monitor.optString("mint")
        if(!validSolanaMint(mint))continue
        key(mint,frame){
            ElevatedCard(Modifier.fillMaxWidth()){
                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TechnicalText(mint)
                    Text(if(monitor.optBoolean("fresh"))tr("سعر مرصود حديث","Fresh observed price") else tr("لا يوجد سعر حديث مؤكد","No confirmed fresh price"))
                    val quote=monitor.optString("quote_mint")
                    val unit=if(quote=="So11111111111111111111111111111111111111112")"SOL"else if(validSolanaMint(quote))quote.take(6)+"…"+quote.takeLast(4)else "—"
                    if(!monitor.isNull("price_quote"))Text(monitor.optString("price_quote")+" "+unit,style=MaterialTheme.typography.titleLarge)
                    if(validSolanaMint(quote))Text(tr("عقد عملة التسعير: ","Quote mint: ")+quote,style=MaterialTheme.typography.labelSmall)
                    Text(tr("تاريخ الشموع: ","Candle history: ")+monitor.optString("history_status","—"),style=MaterialTheme.typography.labelSmall)
                    if(!monitor.isNull("price_age_ms"))Text(tr("عمر السعر: ","Price age: ")+monitor.optLong("price_age_ms")+" ms",style=MaterialTheme.typography.labelSmall)
                    Text(tr("صفقات مستعادة: ","Restored trades: ")+monitor.optInt("restored_trades"),style=MaterialTheme.typography.labelSmall)
                    Text(if(monitor.optBoolean("connected"))tr("الاشتراك مؤكد","Subscription confirmed")else tr("الاشتراك غير مؤكد","Subscription not confirmed"))
                    monitor.optJSONObject("chart")?.let{AutoCandleChart(it,arabic,null)}
                    val ev=monitor.optJSONObject("evidence")
                    Text(tr("شراء / بيع: ","Buys / sells: ")+(ev?.optInt("buys")?:0)+" / "+(ev?.optInt("sells")?:0))
                    OutlinedButton(onClick={if(!openAi(tr("اقرأ بيانات Shrine Live الفعلية للعملة ","Read actual Shrine Live data for ")+mint+tr(" بفريم "," with frame ")+frame+"s"))error=tr("المساعد مشغول أو لديه مسودة","Agent busy or existing draft")},modifier=Modifier.fillMaxWidth()){Text(tr("حلل عبر Codex","Analyze with Codex"))}
                }
            }
        }
    }
}
