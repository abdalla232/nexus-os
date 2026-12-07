package com.nexus.os

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ShowChart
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

@Composable internal fun ShrineLivePanel(bridge:NexusChatState,arabic:Boolean,initialMint:String="",foreground:Boolean,openAi:(String)->Boolean){
    fun tr(a:String,b:String)=if(arabic)a else b
    var first by rememberSaveable(initialMint){mutableStateOf(initialMint)}
    var second by rememberSaveable{mutableStateOf("")}
    var frame by rememberSaveable{mutableStateOf(1)}
    var snapshot by remember(bridge.token){mutableStateOf<JSONObject?>(null)}
    var error by remember(bridge.token){mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var revision by remember{mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    val active=snapshot?.optBoolean("active")==true
    val enabled=snapshot?.optBoolean("enabled")==true
    LaunchedEffect(bridge.connected,bridge.token,frame,foreground){
        if(!bridge.connected){snapshot=null;return@LaunchedEffect}
        if(!foreground)return@LaunchedEffect
        val token=bridge.token
        while(true){
            val requestedRevision=revision
            val requestedFrame=frame
            if(!busy)try{
                val result=marketBridgeRequest(token,"shrine/status",JSONObject().put("frame",requestedFrame))
                if(requestedRevision==revision&&requestedFrame==frame&&token==bridge.token){
                    snapshot=result;error=""
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(requestedRevision==revision&&requestedFrame==frame&&token==bridge.token){
                    error=if(e is GmgnFailure)e.code else gmgnMessage(e,arabic);snapshot=null
                }
            }
            delay(if (busy || snapshot?.optBoolean("active")==true) 1000 else 4000)
        }
    }
    fun request(action:String,body:JSONObject){
        if(busy||!bridge.connected)return
        busy=true
        revision++
        val token=bridge.token
        scope.launch{
            try{
                val result=marketBridgeRequest(token,"shrine/"+action,body)
                if(token==bridge.token){snapshot=result;error=""}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){if(token==bridge.token)error=if(e is GmgnFailure)e.code else gmgnMessage(e,arabic)}
            finally{busy=false}
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ModuleHeading("shrine","Shrine Live",tr("رصد مستقل · قراءة فقط · 15 دقيقة","Independent observation · read only · 15 minutes"),Icons.Outlined.ShowChart)
            val stream = when (snapshot?.optString("stream_state")) {
                "DISCOVERING" -> tr("البحث عن المجمع", "Finding pool")
                "CONNECTING" -> tr("جارٍ الاتصال", "Connecting")
                "STREAMING" -> tr("الرصد نشط", "Observing")
                "PARTIAL" -> tr("تغطية جزئية", "Partial coverage")
                "CONNECT_ERROR", "DISCONNECT" -> tr("انقطع اتصال البث", "Stream disconnected")
                "SUBSCRIPTION_REJECTED" -> tr("تم رفض الاشتراك", "Subscription rejected")
                "EXPIRED_OR_DENIED" -> tr("انتهت الجلسة أو رُفض الإذن", "Session expired or permission denied")
                "DATA_UNAVAILABLE" -> tr("بيانات الرصد غير متاحة", "Observation data unavailable")
                "STOPPED" -> tr("الرصد متوقف", "Observation stopped")
                else -> tr("حالة الرصد غير معروفة", "Observation state unknown")
            }
            when {
                !bridge.connected -> NexusStatus(tr("جسر Termux غير متصل", "Termux bridge disconnected"), error = true)
                error.isNotBlank() -> NexusStatus(error, error = true)
                busy || snapshot == null -> NexusStatus(tr("جارٍ تحديث حالة Shrine", "Loading Shrine status"), loading = true)
                else -> NexusStatus(stream)
            }
            snapshot?.optString("failure")?.takeIf{it.isNotBlank()&&it!="null"}?.let{NexusStatus(it,error=true)}
            if(snapshot!=null&&!enabled)Text(tr("حدّث الجسر وشغّل Shrine من أمر التشغيل الجديد","Update bridge and enable Shrine in launcher"))
            OutlinedTextField(first,{first=it.trim().take(44)},label={Text(tr("عقد العملة الأولى","First mint"))},singleLine=true,enabled=!active&&!busy,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(second,{second=it.trim().take(44)},label={Text(tr("العملة الثانية (اختياري)","Second mint (optional)"))},singleLine=true,enabled=!active&&!busy,modifier=Modifier.fillMaxWidth())
            val mints=listOf(first,second).filter{it.isNotBlank()}
            Button(onClick={request("start",JSONObject().put("mints",JSONArray(mints)).put("approved",true))},
                enabled=bridge.connected&&enabled&&!active&&!busy&&validSolanaMint(first)&&mints.distinct().size==mints.size&&mints.all{validSolanaMint(it)},modifier=Modifier.fillMaxWidth()){
                Text(tr("بدء الرصد فقط","Start observation only"))
            }
            OutlinedButton(onClick={request("stop",JSONObject())},enabled=bridge.connected&&active&&!busy,modifier=Modifier.fillMaxWidth()){Text(tr("إيقاف الرصد","Stop observation"))}
            snapshot?.let { status ->
                val count = status.optString("accepted", "—")
                val remaining = status.optString("remaining_seconds", "—")
                Text(tr("الصفقات المسجلة · ", "Recorded trades · ") + count + "   ·   " +
                    tr("الثواني المتبقية · ", "Seconds remaining · ") + remaining, style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf(1,5,15,30).forEach{f->FilterChip(frame==f,{frame=f},{Text("${f}s")})}}
        }
    }
    val monitors=snapshot?.optJSONArray("monitors")
    for(i in 0 until (monitors?.length()?:0)){
        val monitor=monitors?.optJSONObject(i)?:continue
        val mint=monitor.optString("mint")
        if(!validSolanaMint(mint))continue
        key(mint,frame){
            NexusGlassCard(Modifier.fillMaxWidth()){
                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    TechnicalText(mint)
                    Text(if(monitor.optBoolean("fresh"))tr("سعر مرصود حديث","Fresh observed price") else tr("لا يوجد سعر حديث مؤكد","No confirmed fresh price"))
                    val quote=monitor.optString("quote_mint")
                    val unit=if(quote=="So11111111111111111111111111111111111111112")"SOL"else if(validSolanaMint(quote))quote.take(6)+"…"+quote.takeLast(4)else "—"
                    if(!monitor.isNull("price_quote"))Text(monitor.optString("price_quote")+" "+unit,style=MaterialTheme.typography.titleLarge)
                    if(validSolanaMint(quote))Text(tr("عقد عملة التسعير: ","Quote mint: ")+quote,style=MaterialTheme.typography.labelSmall)
                    val history = when (monitor.optString("history_status")) {
                        "REQUESTED" -> tr("جارٍ التحميل", "Loading")
                        "READY" -> tr("متاح", "Available")
                        "NO_VALID_BARS" -> tr("لا توجد شموع صالحة", "No valid candles")
                        "RATE_LIMITED" -> tr("بلغ المصدر حدّ الطلبات", "Provider rate limit reached")
                        "TIMEOUT" -> tr("انتهت مهلة الطلب", "Request timed out")
                        "INVALID", "UNAVAILABLE" -> tr("غير متاح", "Unavailable")
                        else -> "—"
                    }
                    Text(tr("تاريخ الشموع · ", "Candle history · ") + history, style=MaterialTheme.typography.labelSmall)
                    if(!monitor.isNull("price_age_ms"))Text(tr("عمر السعر: ","Price age: ")+monitor.optLong("price_age_ms")+" ms",style=MaterialTheme.typography.labelSmall)
                    Text(tr("صفقات مستعادة: ","Restored trades: ")+monitor.optInt("restored_trades"),style=MaterialTheme.typography.labelSmall)
                    Text(if(monitor.optBoolean("connected"))tr("الاشتراك مؤكد","Subscription confirmed")else tr("الاشتراك غير مؤكد","Subscription not confirmed"))
                    monitor.optJSONObject("chart")?.takeIf { it.optLong("step_ms") == frame * 1000L }
                        ?.let { AutoCandleChart(it, arabic, null) }
                        ?: NexusStatus(tr("جارٍ تحميل الإطار المختار", "Loading selected timeframe"), loading = true)
                    val evidence = monitor.optJSONObject("evidence")
                    val buys = evidence?.optDouble("buys")?.takeIf(Double::isFinite)
                    val sells = evidence?.optDouble("sells")?.takeIf(Double::isFinite)
                    val ratio = if (buys != null && sells != null && buys + sells > 0) 100 * buys / (buys + sells) else null
                    Text(tr("تدفق الصفقات المرصودة · 60 ثانية", "Observed order flow · 60 seconds"), style = MaterialTheme.typography.titleSmall)
                    AutoFlowBar(tr("نسبة الشراء بالعدد", "Buys by trade count"), ratio, arabic)
                    Text(tr("شراء / بيع · ", "Buys / sells · ") + (buys?.toInt() ?: "—") + " / " + (sells?.toInt() ?: "—"))
                    OutlinedButton(onClick={if(!openAi(tr("اقرأ بيانات Shrine Live الفعلية للعملة ","Read actual Shrine Live data for ")+mint+tr(" بفريم "," with frame ")+frame+"s"))error=tr("المساعد مشغول أو لديه مسودة","Agent busy or existing draft")},modifier=Modifier.fillMaxWidth()){Text(tr("حلل عبر Codex","Analyze with Codex"))}
                }
            }
        }
    }
}
