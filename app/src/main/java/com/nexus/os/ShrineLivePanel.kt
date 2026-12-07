package com.nexus.os

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDirection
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
    val monitors = snapshot?.optJSONArray("monitors")
    var showSetup by rememberSaveable { mutableStateOf(false) }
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
    NexusGlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            when {
                !bridge.connected -> NexusStatus(tr("جسر Termux غير متصل", "Termux bridge disconnected"), error = true)
                error.isNotBlank() -> NexusStatus(error, error = true)
                busy || snapshot == null -> NexusStatus(tr("جارٍ تحديث حالة Shrine", "Loading Shrine status"), loading = true)
                else -> NexusStatus(stream)
            }
            snapshot?.optString("failure")?.takeIf { it.isNotBlank() && it != "null" }?.let { NexusStatus(it, error = true) }
            if (snapshot != null && !enabled) {
                Text(tr("حدّث الجسر وشغّل Shrine من أمر التشغيل الجديد", "Update bridge and enable Shrine in launcher"),
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("رصد للقراءة فقط · 15 دقيقة", "Read-only observation · 15 min"),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                if (active) {
                    OutlinedButton(onClick = { request("stop", JSONObject()) }, enabled = bridge.connected && !busy) {
                        Text(tr("إيقاف الرصد", "Stop observation"))
                    }
                } else {
                    TextButton(onClick = { showSetup = !showSetup }) {
                        Text(tr("إعداد الرصد", "Observation setup"))
                        Icon(if (showSetup) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                    }
                }
            }
            snapshot?.let { status ->
                Text(tr("الصفقات المسجلة", "Trades recorded") + " · " + status.optString("accepted", "—") +
                    "    " + tr("الثواني المتبقية", "Seconds remaining") + " · " + status.optString("remaining_seconds", "—"),
                    style = MaterialTheme.typography.labelSmall)
            }
            AnimatedVisibility(showSetup && !active) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val mintText = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr)
                    OutlinedTextField(first, { first = it.trim().take(44) }, label = { Text(tr("عقد العملة الأولى", "First mint")) },
                        textStyle = mintText, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(second, { second = it.trim().take(44) }, label = { Text(tr("العملة الثانية (اختياري)", "Second mint (optional)")) },
                        textStyle = mintText, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    val mints = listOf(first, second).filter { it.isNotBlank() }
                    Button(onClick = { request("start", JSONObject().put("mints", JSONArray(mints)).put("approved", true)) },
                        enabled = bridge.connected && enabled && !active && !busy && validSolanaMint(first) &&
                            mints.distinct().size == mints.size && mints.all(::validSolanaMint),
                        modifier = Modifier.fillMaxWidth()) {
                        Text(tr("بدء الرصد فقط", "Start observation only"))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 5, 15, 30).forEach { seconds ->
                    FilterChip(frame == seconds, { frame = seconds }, { Text("${seconds}s") })
                }
            }
        }
    }
    if ((monitors?.length() ?: 0) == 0) {
        NexusGlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().heightIn(min = 200.dp).padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically)) {
                Icon(Icons.Outlined.CandlestickChart, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                Text(tr("شارت Shrine", "Shrine chart"), style = MaterialTheme.typography.titleMedium)
                Text(tr("تظهر الشموع عند توفر بيانات الرصد.", "Candles appear when observation data is available."),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    for (i in 0 until (monitors?.length() ?: 0)) {
        val monitor = monitors?.optJSONObject(i) ?: continue
        val mint = monitor.optString("mint")
        if (!validSolanaMint(mint)) continue
        key(mint, frame) {
            ShrineMarket(monitor, mint, frame, arabic, fresh = foreground && active && bridge.connected) {
                if (!openAi(tr("اقرأ بيانات Shrine Live الفعلية للعملة ", "Read actual Shrine Live data for ") + mint +
                        tr(" بفريم ", " with frame ") + frame + "s")) error = tr("المساعد مشغول أو لديه مسودة", "Agent busy or existing draft")
            }
        }
    }
}

@Composable
private fun ShrineMarket(monitor: JSONObject, mint: String, frame: Int, arabic: Boolean, fresh: Boolean, analyze: () -> Unit) {
    fun tr(a: String, b: String) = if (arabic) a else b
    val quote = monitor.optString("quote_mint")
    val price = monitor.marketDecimal("price_quote")
    val stamp = monitor.optLong("last_event_ms").takeIf { it > 0L }?.let(::candleTime)
    val source = when {
        price == null -> tr("السعر المرصود غير متاح", "Observed price unavailable")
        fresh && monitor.optBoolean("fresh") -> tr("صفقة مرصودة حديثاً", "Fresh observed trade")
        else -> tr("آخر صفقة مسجّلة", "Last recorded trade")
    }
    var details by rememberSaveable { mutableStateOf(false) }
    NexusGlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MarketIdentityRow(mint, arabic)
            MarketPrice(price, nativeQuoteLabel(quote), listOfNotNull(source, stamp).joinToString(" · "), arabic)
            val chart = monitor.optJSONObject("chart")?.takeIf { it.optLong("step_ms") == frame * 1000L }
            if (chart != null) AutoCandleChart(chart, arabic, null)
            else NexusStatus(tr("جارٍ تحميل الإطار المختار", "Loading selected timeframe"), loading = true)

            HorizontalDivider()
            val evidence = monitor.optJSONObject("evidence")
            val buys = evidence?.optDouble("buys")?.takeIf { it.isFinite() && it >= 0 }
            val sells = evidence?.optDouble("sells")?.takeIf { it.isFinite() && it >= 0 }
            val ratio = if (buys != null && sells != null && buys + sells > 0) 100 * buys / (buys + sells) else null
            Text(tr("تدفق الصفقات المرصودة · 60 ثانية", "Observed order flow · 60 seconds"), style = MaterialTheme.typography.titleSmall)
            AutoFlowBar(tr("نسبة الشراء بالعدد", "Buys by trade count"), ratio, arabic)
            Text(tr("شراء / بيع", "Buys / sells") + " · " + (buys?.toLong() ?: "—") + " / " + (sells?.toLong() ?: "—"),
                style = MaterialTheme.typography.labelMedium)

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { details = !details }, modifier = Modifier.weight(1f)) {
                    Text(tr("تفاصيل المصدر", "Source details"))
                }
                OutlinedButton(onClick = analyze) { Text(tr("حلل عبر Codex", "Analyze with Codex")) }
            }
            AnimatedVisibility(details) {
                Column {
                    val history = when (monitor.optString("history_status")) {
                        "REQUESTED" -> tr("جارٍ التحميل", "Loading")
                        "READY" -> tr("متاح", "Available")
                        "NO_VALID_BARS" -> tr("لا توجد شموع صالحة", "No valid candles")
                        "RATE_LIMITED" -> tr("بلغ المصدر حدّ الطلبات", "Provider rate limit reached")
                        "TIMEOUT" -> tr("انتهت مهلة الطلب", "Request timed out")
                        "INVALID", "UNAVAILABLE" -> tr("غير متاح", "Unavailable")
                        else -> "—"
                    }
                    Text(tr("تاريخ الشموع", "Candle history") + " · " + history, style = MaterialTheme.typography.labelMedium)
                    Text(tr("صفقات مستعادة", "Restored trades") + " · " + monitor.optInt("restored_trades"), style = MaterialTheme.typography.labelMedium)
                    Text(if (monitor.optBoolean("connected")) tr("الاشتراك مؤكد", "Subscription confirmed")
                        else tr("الاشتراك غير مؤكد", "Subscription not confirmed"), style = MaterialTheme.typography.labelMedium)
                    if (validSolanaMint(quote)) {
                        val clipboard = LocalClipboardManager.current
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("عقد التسعير", "Quote mint") + " · " + marketMintLabel(quote), Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { clipboard.setText(AnnotatedString(quote)) }) {
                                Icon(Icons.Outlined.ContentCopy, tr("نسخ عقد التسعير", "Copy quote mint"))
                            }
                        }
                    }
                }
            }
        }
    }
}
