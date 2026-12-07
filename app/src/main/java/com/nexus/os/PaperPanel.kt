package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat

private suspend fun paperRequest(token:String,action:String,data:JSONObject):JSONObject=withContext(Dispatchers.IO){
    check(action in listOf("status","open","close","mark"))
    val c=URL("http://127.0.0.1:18765/paper/"+action).openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=3000;c.readTimeout=40000
        c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Authorization","Bearer "+token)
        c.setRequestProperty("Content-Type","application/json")
        val bytes=data.toString().toByteArray(Charsets.UTF_8);c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use{it.write(bytes)}
        val code=c.responseCode;val out=ByteArrayOutputStream()
        (if(code==200)c.inputStream else c.errorStream)?.use{input->
            val buf=ByteArray(4096)
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=65536);out.write(buf,0,n)}
        }
        val value=JSONObject(out.toString("UTF-8"))
        if(code!=200)throw GmgnFailure(value.optString("error","HTTP "+code),value.optInt("retry_seconds",0).coerceAtLeast(0),value.optString("scope"))
        check(value.optString("mode")=="PAPER_ONLY"&&value.optString("unit")=="USD_MICRO")
        value
    }finally{c.disconnect()}
}
private fun paperMessage(e:Exception,arabic:Boolean):String{
    fun tr(a:String,b:String)=if(arabic)a else b
    if(e is GmgnFailure)return when(e.code){
        "PAPER_BUSY"->tr("المحرك مشغول بعملية ورقية أخرى.","Paper engine busy.")
        "PAPER_INVALID"->tr("البيانات أو المبلغ غير صالح.","Invalid inputs.")
        "PAPER_STORAGE"->tr("تعذر قراءة أو حفظ السجل؛ لا تكرر الصفقة قبل تحديث المحفظة.","Ledger unavailable; refresh before retrying.")
        "PAPER_CASH"->tr("الرصيد الافتراضي غير كافٍ.","Insufficient virtual cash.")
        "PAPER_DUPLICATE"->tr("يوجد مركز مفتوح لهذه العملة.","An open position already exists for this mint.")
        "PAPER_POSITION_LIMIT"->tr("الحد 5 صفقات مفتوحة.","Maximum 5 open positions.")
        "PAPER_HISTORY_LIMIT"->tr("امتلأ سجل الصفقات؛ الإغلاق ما زال متاحاً.","Trade history limit; closing remains available.")
        "PAPER_QUOTE_IDENTITY"->tr("لم يؤكد مصدر السعر هوية العملة؛ لم تتغير الصفقة.","Quote did not confirm the mint identity; no trade change.")
        "PAPER_CACHED_QUOTE"->tr("رفض التنفيذ لأن السعر مخزن مؤقتاً.","Cached quote refused for execution.")
        "PAPER_QUOTE_SLOW"->tr("جلب السعر استغرق أكثر من الحد الآمن أو زمنه غير معروف؛ لم تُنفذ الصفقة.","Quote too slow or latency unknown; no trade executed.")
        "PAPER_EXECUTION_SLOW"->tr("تجاوزت العملية مهلة التنفيذ المحلية؛ لم تتغير الصفقة.","Local execution deadline exceeded; no trade change.")
        "PAPER_STALE"->tr("لقطة السعر قديمة أو غير مرتبة زمنياً؛ لم تتغير الصفقة.","Stale or unordered quote; no trade change.")
        "PAPER_PRICE"->tr("السعر غير متوفر أو غير صالح.","Price missing or invalid.")
        "PAPER_NOT_FOUND"->tr("المركز غير موجود أو مغلق.","Position missing or closed.")
        "PAPER_VALUE_LIMIT","PAPER_ID_CONFLICT"->tr("رفض المحرك العملية بسبب حدود المحاسبة أو تعارض المعرّف.","Accounting limit or request ID conflict.")
        else->gmgnMessage(e,arabic)
    }
    return gmgnMessage(e,arabic)
}
private fun paperUsd(micro:Long):String=String.format(Locale.US,"$%,.2f",micro/1000000.0)
private fun paperLatency(p:JSONObject,key:String)=if(p.isNull(key)||!p.has(key))"—" else p.optLong(key).toString()+" ms"
private fun paperTime(ms:Long)=SimpleDateFormat("MM-dd HH:mm:ss",Locale.US).format(Date(ms))
@Composable private fun PaperMetric(label:String,value:String,modifier:Modifier=Modifier,color:Color=MaterialTheme.colorScheme.onSurface){
    Column(modifier.padding(3.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,color=color)
    }
}
@Composable private fun PaperNumber(value:String,change:(String)->Unit,label:String,modifier:Modifier=Modifier,enabled:Boolean=true){
    OutlinedTextField(value,{change(it.take(32))},singleLine=true,label={Text(label)},modifier=modifier,enabled=enabled,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
}
@Composable internal fun PaperPanel(state:NexusChatState,arabic:Boolean,initialMint:String,foreground:Boolean,openMarket:()->Unit){
    fun tr(a:String,b:String)=if(arabic)a else b
    val scope=rememberCoroutineScope()
    var wallet by remember{mutableStateOf<JSONObject?>(null)}
    var mint by rememberSaveable{mutableStateOf(initialMint.takeIf{validSolanaMint(it)}.orEmpty())}
    var budget by rememberSaveable{mutableStateOf("")}
    // Illustrative costs, editable; not actual GMGN fees.
    var fee by rememberSaveable{mutableStateOf("1")}
    var slip by rememberSaveable{mutableStateOf("0.5")}
    var busy by remember{mutableStateOf(false)}
    var autoMarks by remember{mutableStateOf(false)}
    var chartRunning by remember{mutableStateOf(false)}
    val chart=remember{TradeChartState()}
    val host=LocalContext.current
    DisposableEffect(host){
        val lifecycle=(host as? LifecycleOwner)?.lifecycle
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){autoMarks=false;chartRunning=false}}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer)}
    }
    var error by remember{mutableStateOf("")}
    var notice by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<JSONObject?>(null)}
    var pendingAction by remember{mutableStateOf("")}
    val rootTab=if(validSolanaMint(initialMint))"1" else "0"
    var tabs by rememberSaveable{mutableStateOf(arrayListOf(rootTab))}
    val tab=tabs.last().toInt()
    fun openTab(index:Int){tabs=NexusNavigation.push(tabs,index.toString(),rootTab)}
    BackHandler(tabs.size>1){chartRunning=false;autoMarks=false;tabs=NexusNavigation.back(tabs,rootTab)}
    var now by remember{mutableLongStateOf(System.currentTimeMillis())}
    val enabled=state.connected&&!busy
    val pos=wallet?.optJSONArray("positions")
    val positions=if(pos==null)emptyList()else List(pos.length().coerceAtMost(5)){pos.getJSONObject(it)}
    val fresh=positions.all{now-it.optLong("mark_at") in 0L..30000L}
    val colors=MaterialTheme.colorScheme
    val pnlColor: (Long)->Color={v->if(v>0)colors.tertiary else if(v<0)colors.error else Color.Unspecified}
    fun request(action:String,body:JSONObject=JSONObject()){
        if(!state.connected||busy)return
        chartRunning=false;autoMarks=false
        busy=true;error="";notice=""
        val token=state.token
        scope.launch{
            try{
                wallet=paperRequest(token,action,body)
                now=System.currentTimeMillis()
                if(action!="status")notice=tr("تم تحديث سجل المحفظة الورقية.","Paper wallet ledger updated.")
                if(action=="open"){budget="";openTab(0)}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                error=paperMessage(e,arabic)
                // Never automatically resubmit a trade after an ambiguous response.
                try{wallet=paperRequest(token,"status",JSONObject())}catch(c:CancellationException){throw c}catch(_:Exception){wallet=null}
            }finally{busy=false}
        }
    }
    LaunchedEffect(state.connected,state.token){
        wallet=null;error=""
        if(state.connected&&!busy)request("status")
    }
    val hasTimedData = positions.isNotEmpty() || chart.candles != null || chartRunning
    LaunchedEffect(foreground,hasTimedData){
        if(foreground && hasTimedData) while(true){now=System.currentTimeMillis();delay(1000)}
    }
    LaunchedEffect(mint){chart.select(mint,chart.frame)}
    LaunchedEffect(chartRunning,state.connected,state.token,tab,mint){
        if(!chartRunning)return@LaunchedEffect
        if(!state.connected||tab !in listOf(1,3)||!validSolanaMint(mint)){chartRunning=false;return@LaunchedEffect}
        val token=state.token
        while(isActive&&chartRunning){
            if(busy){delay(500);continue}
            busy=true
            try{
                val j=gmgnRequest(token,"read",JSONObject().put("action","info").put("address",mint).put("approved",true))
                ensureActive()
                if(j.optBoolean("identity_verified")&&!j.optBoolean("cached")&&j.optString("address")==mint){
                    val price=j.optJSONObject("metrics")?.optDouble("price",Double.NaN)?:Double.NaN
                    chart.quote(mint,price,j.optLong("retrieved_ms"),System.currentTimeMillis())
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){chart.error=gmgnMessage(e,arabic);chartRunning=false;break}
            finally{busy=false}
            delay(3500)
            if(!chartRunning)break
            if(chart.due(android.os.SystemClock.elapsedRealtime())&&!busy){
                busy=true
                try{refreshTradeCandles(chart,token,arabic)}catch(e:CancellationException){throw e}catch(e:Exception){chartRunning=false;break}finally{busy=false}
                delay(3500)
            }
        }
    }
    // Explicit, foreground-only mark refresh. No automated entry or exit.
    LaunchedEffect(autoMarks,state.connected,state.token,tab){
        if(!autoMarks)return@LaunchedEffect
        if(!state.connected||tab!=0){autoMarks=false;return@LaunchedEffect}
        val token=state.token
        var index=0
        while(isActive&&autoMarks){
            if(busy){delay(500);continue}
            val rows=wallet?.optJSONArray("positions")
            val count=rows?.length()?:0
            if(rows==null||count !in 1..2){autoMarks=false;break}
            val id=rows.getJSONObject(index%count).getString("id")
            index=(index+1)%count
            busy=true
            try{
                wallet=paperRequest(token,"mark",JSONObject().put("id",id).put("approved",true))
                now=System.currentTimeMillis();error=""
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=paperMessage(e,arabic);autoMarks=false;break}
            finally{busy=false}
            delay(3500)
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            ModuleIcon("paper",Icons.Outlined.AccountBalanceWallet,Modifier.size(44.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)){Text("Nexus Paper",style=MaterialTheme.typography.titleLarge);Text(tr("محفظة افتراضية · GMGN","Virtual wallet · GMGN"),style=MaterialTheme.typography.labelSmall)}
            IconButton(onClick={request("status")},enabled=enabled){Icon(Icons.Outlined.Refresh,tr("تحديث المحفظة","Refresh wallet"))}
        }
        NexusConnection(state.connected,arabic)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
        wallet?.let{w->
            Text(tr("قيمة المحفظة التقديرية","Estimated wallet value"),style=MaterialTheme.typography.labelMedium)
            Text(paperUsd(w.optLong("marked_equity")),style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
            if(!fresh)Text(tr("بعض الأسعار قديمة؛ ليست قيمة لحظية.","Some marks are stale; not live equity."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelSmall)
            Row(Modifier.fillMaxWidth()){
                PaperMetric(tr("الرصيد الحر","Cash"),paperUsd(w.optLong("cash")),Modifier.weight(1f))
                PaperMetric(tr("رأس المال الأولي","Initial capital"),paperUsd(w.optLong("initial")),Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth()){
                PaperMetric(tr("ربح محقق","Realized P&L"),paperUsd(w.optLong("realized")),Modifier.weight(1f),pnlColor(w.optLong("realized")))
                PaperMetric(tr("ربح غير محقق","Unrealized P&L"),paperUsd(w.optLong("unrealized")),Modifier.weight(1f),pnlColor(w.optLong("unrealized")))
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf(tr("المراكز","Positions"),tr("صفقة","Trade"),tr("السجل","History"),tr("الشارت","Chart")).forEachIndexed{i,t->
                FilterChip(selected=tab==i,onClick={chartRunning=false;autoMarks=false;openTab(i)},enabled=!busy,label={Text(t)},modifier=Modifier.weight(1f))
            }
        }
    }}
    when(tab){
        0->{
            NexusSection(tr("المراكز المفتوحة","Open positions"),positions.size.toString()+" / 5")
            OutlinedButton(onClick={autoMarks=!autoMarks},enabled=autoMarks||enabled&&positions.size in 1..2,modifier=Modifier.fillMaxWidth()){
                Text(if(autoMarks)tr("إيقاف التحديث التلقائي","Stop auto price refresh")else tr("تشغيل تحديث الأسعار تلقائياً","Start auto price refresh"))
            }
            Text(tr("اختياري، لمركز أو مركزين داخل الشاشة فقط. 3.5 ثوانٍ على الأقل بين الطلبات بالإضافة لزمن الجلب. أوقف أي بوت يشارك نفس الحصة.","Optional, for one or two positions in this screen only. At least 3.5s between requests plus fetch time. Stop other bots sharing the quota."),style=MaterialTheme.typography.labelSmall)
            if(positions.isEmpty())NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(20.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
                ModuleIcon("paper",Icons.Outlined.ShowChart,Modifier.size(58.dp))
                Text(if(wallet==null)tr("المحفظة غير محملة","Wallet not loaded")else tr("لا توجد مراكز مفتوحة","No open positions"),style=MaterialTheme.typography.titleLarge)
                Text(tr("اختر عملة لعرض الشارت أو فتح صفقة افتراضية.","Choose a token to view the chart or open a simulated trade."),style=MaterialTheme.typography.bodySmall)
                NexusAction(tr("فتح الشارت","Open chart"),Icons.Outlined.ShowChart,{openTab(3)},Modifier.fillMaxWidth(),!busy)
            }}
            positions.forEach{p->key(p.getString("id")){
                NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    val address=p.getString("mint");val id=p.getString("id")
                    Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){TechnicalText(address)};IconButton(onClick={autoMarks=false;mint=address;openTab(3)},enabled=!busy){Icon(Icons.Outlined.ShowChart,tr("الشارت","Chart"))}}
                    Text(tr("تقييم السعر: ","Marked: ")+paperTime(p.optLong("mark_at"))+if(now-p.optLong("mark_at") !in 0L..30000L)tr(" · قديم"," · Stale")else "",style=MaterialTheme.typography.labelSmall)
                    Row(Modifier.fillMaxWidth()){
                        PaperMetric(tr("المبلغ","Cost"),paperUsd(p.optLong("budget")),Modifier.weight(1f))
                        PaperMetric(tr("قيمة الخروج التقديرية","Est. exit value"),paperUsd(p.optLong("mark_value")),Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth()){
                        PaperMetric(tr("دخول محاكى","Sim. entry"),marketNumber(p.optString("entry").toDoubleOrNull()),Modifier.weight(1f))
                        PaperMetric(tr("مرجع الدخول","Entry reference"),marketNumber(p.optString("entry_quote").toDoubleOrNull()),Modifier.weight(1f))
                    }
                    Text(tr("السعر الفعلي بعد الرسوم: ","Effective entry incl. fee: ")+marketNumber(p.optString("effective_entry").toDoubleOrNull()),style=MaterialTheme.typography.labelSmall)
                    Text(tr("الطلب حتى قرار التنفيذ: ","Request to fill decision: ")+paperLatency(p,"entry_total_ms")+tr(" · عمر الاستلام: "," · Retrieval age: ")+paperLatency(p,"entry_retrieval_age_ms"),style=MaterialTheme.typography.labelSmall)
                    Text(tr("زمن جلب الدخول: ","Entry fetch: ")+paperLatency(p,"entry_latency_ms")+tr(" · الانزلاق: "," · Slippage: ")+p.optString("slip")+"%"+if(p.optInt("entry_cached")==1)tr(" · سعر مخزن (قديم)"," · Cached (legacy)")else "",style=MaterialTheme.typography.labelSmall)
                    Text(tr("عمر السعر منذ الاستلام: ","Age since retrieval: ")+String.format(Locale.US,"%.1f s",((now-p.optLong("mark_at")).coerceAtLeast(0))/1000.0)+tr(" · عمر المصدر غير معروف"," · Provider age unknown"),style=MaterialTheme.typography.labelSmall)
                    Row(Modifier.fillMaxWidth()){
                        PaperMetric(tr("آخر سعر مرجعي","Last reference"),marketNumber(p.optString("mark").toDoubleOrNull()),Modifier.weight(1f))
                        PaperMetric(tr("زمن جلب السعر","Quote fetch"),paperLatency(p,"mark_latency_ms"),Modifier.weight(1f))
                    }
                    PaperMetric(tr("ربح/خسارة تقديرية","Est. P&L"),paperUsd(p.optLong("unrealized")),color=pnlColor(p.optLong("unrealized")))
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        OutlinedButton(onClick={request("mark",JSONObject().put("id",id).put("approved",true))},enabled=enabled,modifier=Modifier.weight(1f)){Text(tr("تحديث السعر","Refresh mark"))}
                        Button(onClick={autoMarks=false;pendingAction="close";pending=JSONObject().put("id",id).put("approved",true)},enabled=enabled,modifier=Modifier.weight(1f).heightIn(min=48.dp),shape=MaterialTheme.shapes.medium){Text(tr("إغلاق ورقي","Paper close"))}
                    }
                }}
            }}
            NexusAction(tr("فتح صفقة افتراضية","Open paper trade"),Icons.Outlined.Add,{autoMarks=false;openTab(1)},Modifier.fillMaxWidth(),!busy)
        }
        1->NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("فتح مركز افتراضي","Open virtual position"),style=MaterialTheme.typography.titleLarge)
            OutlinedTextField(mint,{chartRunning=false;mint=it.trim().take(44)},singleLine=true,enabled=!busy,label={Text(tr("عقد Solana","Solana mint"))},modifier=Modifier.fillMaxWidth())
            if(validSolanaMint(mint)){
                NexusAction(if(chartRunning)tr("إيقاف تحديث الشارت","Stop chart")else tr("تشغيل الشارت","Start chart"),Icons.Outlined.ShowChart,{autoMarks=false;chartRunning=!chartRunning},Modifier.fillMaxWidth(),chartRunning||enabled)
                TradeChartView(chart,arabic,chartRunning,now,{chart.select(mint,it)},mint=mint)
            }
            PaperNumber(budget,{budget=it},tr("المبلغ USD","Budget USD"),Modifier.fillMaxWidth(),!busy)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                PaperNumber(fee,{fee=it},tr("رسوم لكل جهة %","Fee per side %"),Modifier.weight(1f),!busy)
                PaperNumber(slip,{slip=it},tr("انزلاق لكل جهة %","Slippage per side %"),Modifier.weight(1f),!busy)
            }
            Text(tr("قيم التكلفة افتراضية وقابلة للتعديل. الشراء والبيع يتطلبان طلب سعر جديد، ولا يستخدمان الكاش. عمر السعر لدى GMGN غير معروف؛ الانزلاق تقدير ثابت وليس محاكاة عمق السوق.","Editable hypothetical costs. Buy and sell require a new uncached request. Provider price age is unknown; fixed slippage is not a market-depth model."),style=MaterialTheme.typography.bodySmall)
            val b=budget.toDoubleOrNull();val f=fee.toDoubleOrNull();val s=slip.toDoubleOrNull()
            val valid=b!=null&&b.isFinite()&&b>=.01&&b<=((wallet?.optLong("cash")?:0L)/1000000.0)&&f!=null&&f.isFinite()&&f in 0.0..10.0&&s!=null&&s.isFinite()&&s in 0.0..20.0&&validSolanaMint(mint)
            Button(onClick={
                chartRunning=false;autoMarks=false
                pendingAction="open"
                pending=JSONObject().put("id",UUID.randomUUID().toString()).put("mint",mint).put("budget",budget).put("fee",fee).put("slippage",slip).put("approved",true)
            },enabled=enabled&&wallet!=null&&valid,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=MaterialTheme.shapes.medium){Icon(Icons.Outlined.Add,null);Spacer(Modifier.width(6.dp));Text(tr("شراء ورقي","Paper buy"),fontWeight=FontWeight.Bold)}
            OutlinedButton(onClick=openMarket,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(tr("اختيار عملة من GMGN","Choose token from GMGN"))}
        }}
        3->{
            OutlinedTextField(mint,{chartRunning=false;mint=it.trim().take(44)},singleLine=true,enabled=!busy,label={Text(tr("عقد Solana","Solana mint"))},modifier=Modifier.fillMaxWidth())
            NexusAction(tr("اختيار من GMGN","Choose from GMGN"),Icons.Outlined.Search,openMarket,Modifier.fillMaxWidth(),!busy,false)
            NexusAction(if(chartRunning)tr("إيقاف تحديث الشارت","Stop chart")else tr("تشغيل تحديث الشارت","Start chart"),Icons.Outlined.ShowChart,{autoMarks=false;chartRunning=!chartRunning},Modifier.fillMaxWidth(),chartRunning||enabled&&validSolanaMint(mint))
            val mintPositions=positions.filter{it.optString("mint")==mint}
            val entry=mintPositions.firstOrNull()?.optString("entry")?.toDoubleOrNull()
            TradeChartView(chart,arabic,chartRunning,now,{chart.select(mint,it)},entry,mint)
            if(mintPositions.isNotEmpty()) NexusGlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexusSection(tr("مراكز هذه العملة", "Positions for this token"), mintPositions.size.toString())
                    mintPositions.forEach { position ->
                        val pnl=position.optString("unrealized").toLongOrNull()
                        val isFresh=now-position.optLong("mark_at") in 0L..30000L
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PaperMetric(tr("دخول محاكى", "Sim. entry"), marketNumber(position.optString("entry").toDoubleOrNull()), Modifier.weight(1f))
                            PaperMetric(if(isFresh) tr("ربح/خسارة تقديرية", "Est. P&L") else tr("ربح/خسارة بتقييم قديم", "P&L at stale mark"),
                                pnl?.let(::paperUsd) ?: "—", Modifier.weight(1f), color=pnl?.let(pnlColor) ?: Color.Unspecified)
                        }
                    }
                    TextButton(onClick={chartRunning=false;openTab(0)}){Text(tr("إدارة المراكز", "Manage positions"))}
                }
            }
            NexusAction(tr("صفقة ورقية جديدة","New paper trade"),Icons.Outlined.Add,{chartRunning=false;openTab(1)},Modifier.fillMaxWidth(),!busy&&validSolanaMint(mint))
        }
        2->{
            wallet?.let{w->
                Row(Modifier.fillMaxWidth()){
                    PaperMetric(tr("صفقات مغلقة","Closed"),w.optInt("closed_count").toString(),Modifier.weight(1f))
                    val n=w.optInt("closed_count");val wins=w.optInt("wins")
                    PaperMetric(tr("نسبة النجاح","Win rate"),if(n==0)"—" else String.format(Locale.US,"%.1f%%",100.0*wins/n),Modifier.weight(1f))
                }
                NexusSection(tr("آخر 20 صفقة مغلقة","Latest 20 closed trades"))
                w.optJSONArray("recent_closed")?.let{a->
                    for(i in 0 until a.length().coerceAtMost(20)){
                        val p=a.getJSONObject(i);val pnl=p.optLong("proceeds")-p.optLong("budget")
                        NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            TechnicalText(p.optString("mint"))
                            Text(paperTime(p.optLong("closed")),style=MaterialTheme.typography.labelSmall)
                            Row(Modifier.fillMaxWidth()){
                                PaperMetric(tr("الدخول","Entry cost"),paperUsd(p.optLong("budget")),Modifier.weight(1f))
                                PaperMetric(tr("الخروج","Proceeds"),paperUsd(p.optLong("proceeds")),Modifier.weight(1f))
                                PaperMetric("P&L",paperUsd(pnl),Modifier.weight(1f),pnlColor(pnl))
                            }
                            Text(tr("مرجع / تنفيذ الدخول: ","Entry reference / fill: ")+marketNumber(p.optString("entry_quote").toDoubleOrNull())+" / "+marketNumber(p.optString("entry").toDoubleOrNull()),style=MaterialTheme.typography.labelSmall)
                            Text(tr("مرجع / تنفيذ الخروج: ","Exit reference / fill: ")+marketNumber(p.optString("exit_quote").toDoubleOrNull())+" / "+marketNumber(p.optString("exit").toDoubleOrNull()),style=MaterialTheme.typography.labelSmall)
                            Text(tr("زمن الجلب دخول / خروج: ","Fetch latency entry / exit: ")+paperLatency(p,"entry_latency_ms")+" / "+paperLatency(p,"exit_latency_ms"),style=MaterialTheme.typography.labelSmall)
                            Text(tr("السعر الفعلي للدخول بعد الرسوم: ","Effective entry incl. fee: ")+marketNumber(p.optString("effective_entry").toDoubleOrNull()),style=MaterialTheme.typography.labelSmall)
                            Text(tr("الطلب حتى القرار دخول/خروج: ","Request-to-decision entry/exit: ")+paperLatency(p,"entry_total_ms")+" / "+paperLatency(p,"exit_total_ms"),style=MaterialTheme.typography.labelSmall)
                            Text(tr("عمر الاستلام دخول/خروج: ","Retrieval age entry/exit: ")+paperLatency(p,"entry_retrieval_age_ms")+" / "+paperLatency(p,"exit_retrieval_age_ms"),style=MaterialTheme.typography.labelSmall)
                            Text(tr("رسوم/انزلاق لكل جهة: ","Fee/slippage per side: ")+p.optString("fee")+"% / "+p.optString("slip")+"%",style=MaterialTheme.typography.labelSmall)
                        }}
                    }
                }
            }
        }
    }
    pending?.let{body->
        val action=pendingAction
        AlertDialog(onDismissRequest={pending=null},title={Text(if(action=="open")tr("شراء ورقي؟","Paper buy?")else tr("إغلاق المركز ورقياً؟","Paper close?"))},
            text={Text(if(action=="open")tr("خصم افتراضي بقيمة "+body.optString("budget")+" USD بعد جلب سعر صالح. لا أموال حقيقية.","Simulated debit of "+body.optString("budget")+" USD after a valid quote. No real funds.")else tr("سيُحتسب الخروج بسعر مرجعي حديث مع تكاليف المحاكاة.","Exit uses a recent reference quote and simulated costs."))},
            confirmButton={TextButton(onClick={pending=null;request(action,body)},enabled=enabled){Text(tr("تنفيذ ورقي","Simulate"))}},
            dismissButton={TextButton(onClick={pending=null}){Text(tr("إلغاء","Cancel"))}})
    }
    Text(tr("يدوي فقط. لا وقف خسارة أو أهداف آلية بعد. الأسعار مرجعية وقد لا تكون قابلة للتنفيذ؛ لا توجد محاكاة لعمق السيولة أو إمكانية البيع.","Manual only. No automatic stops or targets yet. Reference quotes may not be executable; no depth or sellability simulation."),style=MaterialTheme.typography.labelSmall)
}
