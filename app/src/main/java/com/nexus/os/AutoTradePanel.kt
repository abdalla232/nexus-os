package com.nexus.os

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.math.BigDecimal
import java.util.UUID
import java.util.Locale

private const val START_CENTS=10000L
private const val MAX_CENTS=100000000L
private data class AutoPosition(val mint:String,val cost:Long,val qty:String,val entry:Double,val strategy:String,val opened:Long)
private data class AutoWallet(val cash:Long,val funding:Long,val count:Int,val journal:List<AutoRow>,val positions:List<AutoPosition>,val realized:Long,val closed:Int,val recent:List<AutoClosed>)
private data class AutoClosed(val mint:String,val cost:Long,val proceeds:Long,val strategy:String,val time:Long,val reason:String)
private data class AutoRow(val mint:String,val action:String,val reason:String,val time:Long)
private data class AutoQuote(val price:Double,val retrieved:Long,val latency:Long?)
private const val PRICE_POLL_DELAY_MS=3500L
private const val RESEARCH_SAMPLE_MS=35000L
private class AutoStore(context:Context):SQLiteOpenHelper(context,"nexus-auto-research-v1.db",null,2){
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE treasury(id INTEGER PRIMARY KEY CHECK(id=1),cash INTEGER NOT NULL CHECK(cash>=0),funding INTEGER NOT NULL CHECK(funding>=0))")
        db.execSQL("INSERT INTO treasury VALUES(1,10000,10000)")
        db.execSQL("CREATE TABLE funding(id TEXT PRIMARY KEY,amount INTEGER NOT NULL CHECK(amount>0),time INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE journal(id INTEGER PRIMARY KEY AUTOINCREMENT,session TEXT NOT NULL,mint TEXT NOT NULL,time INTEGER NOT NULL,action TEXT NOT NULL,reason TEXT NOT NULL,version TEXT NOT NULL,evidence TEXT NOT NULL)")
    createTrades(db)
    }
    private fun createTrades(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE auto_positions(mint TEXT PRIMARY KEY,cost INTEGER NOT NULL CHECK(cost>0),qty TEXT NOT NULL,entry REAL NOT NULL CHECK(entry>0),strategy TEXT NOT NULL,opened INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE auto_closed(id INTEGER PRIMARY KEY AUTOINCREMENT,mint TEXT NOT NULL,cost INTEGER NOT NULL,proceeds INTEGER NOT NULL,entry REAL NOT NULL,exit REAL NOT NULL,strategy TEXT NOT NULL,opened INTEGER NOT NULL,closed INTEGER NOT NULL,reason TEXT NOT NULL)")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){check(oldVersion==1&&newVersion==2);createTrades(db)}
    fun read():AutoWallet{
        val db=readableDatabase
        val (cash,funding)=db.rawQuery("SELECT cash,funding FROM treasury WHERE id=1",null).use{check(it.moveToFirst());it.getLong(0) to it.getLong(1)}
        val count=db.rawQuery("SELECT COUNT(*) FROM journal",null).use{check(it.moveToFirst());it.getInt(0)}
        val rows=mutableListOf<AutoRow>()
        db.rawQuery("SELECT mint,action,reason,time FROM journal ORDER BY id DESC LIMIT 20",null).use{
            while(it.moveToNext())rows.add(AutoRow(it.getString(0),it.getString(1),it.getString(2),it.getLong(3)))
        }
        val positions=mutableListOf<AutoPosition>()
        db.rawQuery("SELECT mint,cost,qty,entry,strategy,opened FROM auto_positions",null).use{while(it.moveToNext())positions.add(AutoPosition(it.getString(0),it.getLong(1),it.getString(2),it.getDouble(3),it.getString(4),it.getLong(5)))}
        val (realized,closed)=db.rawQuery("SELECT COALESCE(SUM(proceeds-cost),0),COUNT(*) FROM auto_closed",null).use{check(it.moveToFirst());it.getLong(0) to it.getInt(1)}
        val recent=mutableListOf<AutoClosed>()
        db.rawQuery("SELECT mint,cost,proceeds,strategy,closed,reason FROM auto_closed ORDER BY id DESC LIMIT 20",null).use{while(it.moveToNext())recent.add(AutoClosed(it.getString(0),it.getLong(1),it.getLong(2),it.getString(3),it.getLong(4),it.getString(5)))}
        check(cash+positions.sumOf{it.cost}==funding+realized){"Auto ledger invariant"}
        return AutoWallet(cash,funding,count,rows,positions,realized,closed,recent)
    }
    fun topup(id:String,amount:Long){
        require(amount in 1..MAX_CENTS)
        val db=writableDatabase
        db.beginTransaction()
        try{
            val existing=db.rawQuery("SELECT amount FROM funding WHERE id=?",arrayOf(id)).use{if(it.moveToFirst())it.getLong(0) else null}
            if(existing!=null){check(existing==amount)}
            else{
                val current=db.rawQuery("SELECT funding FROM treasury WHERE id=1",null).use{check(it.moveToFirst());it.getLong(0)}
                check(current+amount<=MAX_CENTS)
                db.execSQL("INSERT INTO funding VALUES(?,?,?)",arrayOf<Any>(id,amount,System.currentTimeMillis()))
                db.execSQL("UPDATE treasury SET cash=cash+?,funding=funding+? WHERE id=1",arrayOf<Any>(amount,amount))
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    // Atomic virtual ledger mutation and evidence journal. Never uses the manual ledger.
    fun experiment(session:String,e:AutoEvidence,p:AutoEvidence?,choice:AutoStrategyChoice?,security:JSONObject?,snapshot:JSONObject,allowed:Set<String>,allowEntry:Boolean,manualClose:Boolean=false):AutoDecision{
        require(allowed.size in 1..2&&e.mint in allowed&&allowed.all{validSolanaMint(it)})
        val db=writableDatabase
        db.beginTransaction()
        try{
            val w=read()
            val now=System.currentTimeMillis()
            val pos=w.positions.firstOrNull{it.mint==e.mint}
            val strategy=pos?.strategy?:choice?.name?:"WAIT"
            var decision=AutoDecision("WAIT","AUTO_NO_ENTRY")
            val fresh=AutoExperiment.fresh(e,now)&&snapshot.optLong("elapsed_ms",-1) in 0L..5000L
            if(!fresh)decision=AutoDecision("WAIT","STALE_OR_CACHED")
            else if(pos!=null&&e.time>pos.opened){
                val why=if(manualClose)"OWNER_CLOSE" else AutoExperiment.exit(pos.entry,p,e,now)
                if(why!=null){
                    val amount=AutoExperiment.proceeds(pos.qty,e.price!!)
                    db.execSQL("INSERT INTO auto_closed(mint,cost,proceeds,entry,exit,strategy,opened,closed,reason) VALUES(?,?,?,?,?,?,?,?,?)",arrayOf<Any>(e.mint,pos.cost,amount,pos.entry,e.price,pos.strategy,pos.opened,now,why))
                    db.execSQL("DELETE FROM auto_positions WHERE mint=?",arrayOf(e.mint))
                    db.execSQL("UPDATE treasury SET cash=cash+? WHERE id=1",arrayOf(amount))
                    decision=AutoDecision("EXIT",why)
                }else decision=AutoDecision("HOLD","AUTO_MONITOR")
            }else if(pos==null&&allowEntry&&choice!=null&&e.time-choice.sample in 1L..300000L&&AutoExperiment.entry(strategy,p,e,now)){
                val cost=AutoExperiment.budget(w.cash,w.funding,w.realized,w.positions.size)
                val lastClose=db.rawQuery("SELECT MAX(closed) FROM auto_closed WHERE mint=?",arrayOf(e.mint)).use{check(it.moveToFirst());if(it.isNull(0))0L else it.getLong(0)}
                if(w.count>=19990||cost==0L||now-lastClose<35000L)decision=AutoDecision("WAIT","AUTO_RISK_LIMIT")
                else if(!autoSecurity(security,e.mint,now))decision=AutoDecision("WAIT","AUTO_SECURITY")
                else{
                    val qty=AutoExperiment.quantity(cost,e.price!!)
                    db.execSQL("INSERT INTO auto_positions VALUES(?,?,?,?,?,?)",arrayOf<Any>(e.mint,cost,qty,e.price,strategy,now))
                    db.execSQL("UPDATE treasury SET cash=cash-? WHERE id=1",arrayOf(cost))
                    decision=AutoDecision("ENTER",strategy)
                }
            }
            val audit=JSONObject().put("current",snapshot).put("previous",p?.let{evidenceJson(it)}?:JSONObject.NULL)
                .put("shadow_momentum_entry",AutoExperiment.entry("MOMENTUM",p,e,now)).put("shadow_flow_entry",AutoExperiment.entry("FLOW",p,e,now))
                .put("strategy",strategy).put("advisor_model",choice?.model?:JSONObject.NULL).put("advisor_sample",choice?.sample?:JSONObject.NULL)
                .put("security",security?:JSONObject.NULL).put("fee_per_side_pct",1).put("slippage_per_side_pct",0.5)
            val record=audit.toString();check(record.length<=16384)
            // Preserve exit ability at journal capacity. No new entries; retain all prior records.
            if(w.count>=20000&&decision.action!="EXIT")return AutoDecision("WAIT","AUTO_JOURNAL_FULL")
            db.execSQL("INSERT INTO journal(session,mint,time,action,reason,version,evidence) VALUES(?,?,?,?,?,?,?)",arrayOf<Any>(session,e.mint,now,decision.action,decision.reason,AutoExperiment.VERSION,record))
            db.setTransactionSuccessful()
            return decision
        }finally{db.endTransaction()}
    }
    fun append(session:String,mint:String,time:Long,decision:AutoDecision,evidence:JSONObject,version:String=AutoPolicy.VERSION){
        require(validSolanaMint(mint))
        val db=writableDatabase
        db.beginTransaction()
        try{
            val count=db.rawQuery("SELECT COUNT(*) FROM journal",null).use{check(it.moveToFirst());it.getInt(0)}
            check(count<20000){"Journal capacity reached"}
            db.execSQL("INSERT INTO journal(session,mint,time,action,reason,version,evidence) VALUES(?,?,?,?,?,?,?)",
                arrayOf<Any>(session,mint,time,decision.action,decision.reason,version,evidence.toString().take(16384)))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
}
private fun autoMoney(cents:Long)=String.format(Locale.US,"$%,.2f",cents/100.0)
private fun autoValue(m:JSONObject,key:String)=m.optDouble(key,Double.NaN).takeIf{it.isFinite()&&it>=0}
private fun autoEvidence(j:JSONObject,mint:String):AutoEvidence?{
    if(j.optString("source")!="GMGN"||j.optString("action")!="info"||j.optString("address")!=mint||!j.optBoolean("identity_verified"))return null
    if(j.optJSONObject("token")?.optString("platform") !in setOf("Pump.fun","pool_pump_amm"))return null
    val m=j.optJSONObject("metrics")?:return null
    return AutoEvidence(mint,j.optLong("retrieved_ms"),autoValue(m,"price"),autoValue(m,"liquidity"),
        autoValue(m,"market_cap"),autoValue(m,"volume_5m"),autoValue(m,"buys_5m"),autoValue(m,"sells_5m"),
        autoValue(m,"buy_volume_5m"),autoValue(m,"sell_volume_5m"),j.optBoolean("cached"))
}
private fun autoReason(reason:String,ar:Boolean):String=if(!ar)reason else when(reason){
    "BASELINE"->"جمع أول لقطة مرجعية"
    "STALE_OR_CACHED"->"لقطة قديمة أو مخزنة"
    "GAP"->"فجوة بين الملاحظات"
    "INCOMPLETE"->"معطيات ناقصة"
    "INVALID"->"معطيات غير صالحة"
    "LOW_ACTIVITY"->"نشاط غير كافٍ"
    "LIQUIDITY_RISK"->"خطر تراجع السيولة"
    "DEMAND_WEAKENING"->"ضعف الطلب"
    "MOMENTUM_CANDIDATE"->"زخم مرشح للدراسة"
    "NO_ALIGNMENT"->"المؤشرات غير متوافقة"
    "IDENTITY"->"هوية العملة غير مؤكدة"
    "OWNER_CLOSE"->"إغلاق بطلب المستخدم"
    "PRICE_STOP"->"تحقق حد انخفاض السعر"
    "AUTO_SECURITY"->"فحص الأمان غير مكتمل أو مرفوض"
    "AUTO_RISK_LIMIT"->"حدود المخاطرة أو مهلة إعادة الدخول"
    "AUTO_JOURNAL_FULL"->"سجل القرارات ممتلئ"
    "AUTO_NO_ENTRY"->"لا إشارة دخول مؤهلة"
    "AUTO_MONITOR"->"استمرار متابعة المركز"
    else->reason
}
@Composable internal fun AutoTradePanel(state:NexusChatState,arabic:Boolean,initialMint:String,openMarket:()->Unit){
    fun tr(a:String,b:String)=if(arabic)a else b
    val host=LocalContext.current
    val context=host.applicationContext
    val store=remember(context){AutoStore(context)}
    val scope=rememberCoroutineScope()
    var wallet by remember{mutableStateOf<AutoWallet?>(null)}
    var first by remember{mutableStateOf(initialMint.takeIf{validSolanaMint(it)}.orEmpty())}
    var second by remember{mutableStateOf("")}
    var amount by remember{mutableStateOf("")}
    var running by remember{mutableStateOf(false)}
    var codexMode by remember{mutableStateOf(false)}
    var advisorBusy by remember{mutableStateOf(false)}
    var pauseEntries by remember{mutableStateOf(false)}
    var closeRequested by remember{mutableStateOf<Set<String>>(emptySet())}
    var advisorError by remember{mutableStateOf("")}
    var choices by remember{mutableStateOf<Map<String,AutoStrategyChoice>>(emptyMap())}
    var fundingBusy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var latest by remember{mutableStateOf<Map<String,AutoRow>>(emptyMap())}
    var quotes by remember{mutableStateOf<Map<String,AutoQuote>>(emptyMap())}
    var quoteNow by remember{mutableLongStateOf(System.currentTimeMillis())}
    val chart=remember{TradeChartState()}
    var chartEnabled by remember{mutableStateOf(true)}
    LaunchedEffect(first,second){if(chart.mint !in listOf(first,second)||chart.mint.isBlank())chart.select(first,chart.frame)}
    LaunchedEffect(Unit){while(isActive){quoteNow=System.currentTimeMillis();delay(1000)}}
    val prefs=remember(context){context.getSharedPreferences("auto_selection_v1",Context.MODE_PRIVATE)}
    LaunchedEffect(Unit){
        first=if(validSolanaMint(initialMint))initialMint else prefs.getString("first","").orEmpty()
        second=prefs.getString("second","").orEmpty().takeIf{it!=first}.orEmpty()
        try{wallet=withContext(Dispatchers.IO){store.read()}}catch(e:Exception){if(e is CancellationException)throw e;error=tr("تعذر قراءة المحفظة","Ledger unavailable")}
    }
    DisposableEffect(host){
        val lifecycle=(host as? LifecycleOwner)?.lifecycle
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP)running=false}
        lifecycle?.addObserver(observer)
        onDispose{lifecycle?.removeObserver(observer)}
    }
    val valid=validSolanaMint(first)&&(second.isBlank()||validSolanaMint(second)&&second!=first)
    val held=wallet?.positions.orEmpty()
    val canResume=held.all{it.mint in listOf(first,second)}&&(held.isEmpty()||codexMode)
    // Runs only while this panel is composed and the connection is authorized.
    LaunchedEffect(running,state.connected,state.token){
        if(!running)return@LaunchedEffect
        if(!state.connected){running=false;return@LaunchedEffect}
        val mints=listOf(first,second).filter{it.isNotBlank()}
        val token=state.token
        val session=UUID.randomUUID().toString()
        val previous=mutableMapOf<String,AutoEvidence>()
        val lastJournal=mutableMapOf<String,Long>()
        val reviewed=mutableMapOf<String,Long>()
        val security=mutableMapOf<String,JSONObject>()
        val experimentMode=codexMode
        try{
            wallet=withContext(Dispatchers.IO){store.read()}
            if(wallet?.positions.orEmpty().isNotEmpty())pauseEntries=true
            if(wallet?.positions.orEmpty().any{it.mint !in mints}||wallet?.positions.orEmpty().isNotEmpty()&&!experimentMode){running=false;return@LaunchedEffect}
        }catch(e:CancellationException){throw e}catch(e:Exception){error=tr("تعذر استعادة سجل المحفظة","Ledger recovery failed");running=false;return@LaunchedEffect}
        while(isActive&&running){
            for(mint in mints){
                if(!isActive||!running)break
                try{
                    val j=gmgnRequest(token,"read",JSONObject().put("action","info").put("address",mint).put("approved",true))
                    ensureActive()
                    if(!running)break
                    val e=autoEvidence(j,mint)
                    val now=System.currentTimeMillis()
                    val price=e?.price
                    if(e!=null&&price!=null&&price>0&&!e.cached&&now-e.time in 0L..10_000L){
                        quotes=quotes+(mint to AutoQuote(price,e.time,j.optLong("elapsed_ms",-1).takeIf{it>=0}))
                        quoteNow=now
                        chart.quote(mint,price,e.time,now)
                    }else{
                        quotes=quotes-mint
                    }
                    val tick=android.os.SystemClock.elapsedRealtime()
                    val last=lastJournal[mint]
                    // Fast display refresh is separate from strategy observations.
                    // Preserve the research policy's 15–90 s comparison window.
                    val position=wallet?.positions?.firstOrNull{it.mint==mint}
                    val closeNow=experimentMode&&position!=null&&e!=null&&(mint in closeRequested||AutoExperiment.exit(position.entry,null,e,now)!=null)
                    if(last==null||tick-last>=RESEARCH_SAMPLE_MS||closeNow){
                        val prior=previous[mint]
                        val baseline=if(e==null)AutoDecision("WAIT","IDENTITY")else AutoPolicy.evaluate(prior,e,now)
                        var decision=baseline
                        if(experimentMode&&e!=null){
                            // Only a later observed quote can execute; AI is advisory and never writes the ledger.
                            val active=wallet?.positions.orEmpty()
                            val lastReview=reviewed[mint]
                            // Re-review only on a fixed cadence while flat, never reactively after a loss.
                            if(active.isEmpty()&&lastReview!=null&&tick-lastReview>=300000L)choices=choices-mint
                            val choice=choices[mint]
                            val candidate=!pauseEntries&&choice!=null&&e.time-choice.sample in 1L..300000L&&AutoExperiment.entry(choice.name,prior,e,now)
                            if(candidate&&active.none{it.mint==mint}&&!autoSecurity(security[mint],mint,now)){
                                wallet=withContext(Dispatchers.IO){store.append(session,mint,now,AutoDecision("WAIT","AUTO_SECURITY"),j);store.read()}
                                delay(PRICE_POLL_DELAY_MS)
                                ensureActive()
                                if(!running)break
                                val sec=gmgnRequest(token,"read",JSONObject().put("action","security").put("address",mint).put("approved",true))
                                ensureActive()
                                security[mint]=sec
                                decision=AutoDecision("WAIT","AUTO_SECURITY")
                            }else{
                                ensureActive()
                                if(!running)break
                                // Small bounded local transaction, on main dispatcher so Stop cannot interleave.
                                decision=store.experiment(session,e,prior,choice,security[mint],j,mints.toSet(),!pauseEntries,mint in closeRequested)
                                if(decision.action=="EXIT"){closeRequested=closeRequested-mint;choices=choices-mint}
                                wallet=withContext(Dispatchers.IO){store.read()}
                            }
                            if(!pauseEntries&&active.isEmpty()&&wallet?.positions.orEmpty().isEmpty()&&prior!=null&&AutoExperiment.fresh(e,now)&&
                                baseline.reason !in setOf("INCOMPLETE","INVALID","GAP","STALE_OR_CACHED","LOW_ACTIVITY","LIQUIDITY_RISK")&&
                                (choice==null||choice.name=="WAIT")&&(reviewed[mint]==null||tick-reviewed.getValue(mint)>=180000L)){
                                reviewed[mint]=tick
                                advisorBusy=true;advisorError=""
                                try{
                                    val suggestion=autoAdvisor(token,prior,e)
                                    ensureActive()
                                    if(running){
                                        val record=JSONObject().put("previous",evidenceJson(prior)).put("current",evidenceJson(e))
                                            .put("strategy",suggestion.name).put("model",suggestion.model).put("sample_ms",suggestion.sample)
                                        store.append(session,mint,System.currentTimeMillis(),AutoDecision("ADVISOR",suggestion.name),record,AutoExperiment.VERSION)
                                        choices=choices+(mint to suggestion)
                                        wallet=withContext(Dispatchers.IO){store.read()}
                                    }
                                }catch(c:CancellationException){throw c}
                                catch(ex:Exception){
                                    advisorError=tr("تعذر تحليل Codex؛ لا دخول جديد","Codex review unavailable; no new entry")
                                    choices=choices-mint
                                }finally{advisorBusy=false}
                            }
                        }else wallet=withContext(Dispatchers.IO){store.append(session,mint,now,decision,j);store.read()}
                        if(!closeNow&&e!=null&&!e.cached&&now-e.time in 0L..30_000L&&e.time>(prior?.time?:0L))previous[mint]=e
                        latest=latest+(mint to AutoRow(mint,decision.action,decision.reason,now))
                        if(!closeNow)lastJournal[mint]=tick
                    }
                    error=""
                }catch(e:CancellationException){throw e}
                catch(e:GmgnFailure){
                    error=gmgnMessage(e,arabic)
                    previous.remove(mint)
                    quotes=quotes-mint
                    if(e.code in listOf("GUARDIAN_PAUSED","GMGN_DISABLED","GMGN_AUTH","GMGN_RATE_LIMIT","unauthorized")){running=false;break}
                }catch(e:Exception){error=tr("توقفت المراقبة: خطأ في البيانات أو السجل","Monitoring stopped: data or ledger error");running=false;break}
                delay(PRICE_POLL_DELAY_MS)
                if(isActive&&running&&chartEnabled&&chart.mint==mint&&chart.due(android.os.SystemClock.elapsedRealtime())){
                    try{refreshTradeCandles(chart,token,arabic)}catch(e:CancellationException){throw e}catch(e:Exception){error=gmgnMessage(e,arabic);running=false;break}
                    delay(PRICE_POLL_DELAY_MS)
                }
            }
        }
    }
    NexusConnection(state.connected,arabic)
    ModuleHeading("auto", "Nexus AutoTrade",tr("مختبر Codex · تداول ورقي فقط","Codex lab · paper only"),Icons.Outlined.SmartToy)
    NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(tr("محفظة التلقائي المستقلة","Independent auto wallet"),style=MaterialTheme.typography.titleMedium)
        Text(wallet?.let{autoMoney(it.cash)}?:"—",style=MaterialTheme.typography.headlineLarge)
        Text(tr("إجمالي التمويل: ","Total funding: ")+(wallet?.let{autoMoney(it.funding)}?:"—"))
        Text(tr("الرصيد الحر · لا أموال حقيقية","Free cash · no real funds"),style=MaterialTheme.typography.labelSmall)
        Text(tr("ربح/خسارة محققة: ","Realized P&L: ")+(wallet?.let{autoMoney(it.realized)}?:"—")+" · "+tr("مغلقة: ","Closed: ")+(wallet?.closed?:0),style=MaterialTheme.typography.bodyMedium)
        wallet?.positions?.forEach{pos->
            Text(pos.mint.take(8)+"… · "+pos.strategy+" · "+autoMoney(pos.cost),style=MaterialTheme.typography.labelMedium)
            val q=quotes[pos.mint]?.takeIf{running&&quoteNow-it.retrieved in 0L..15000L}
            val marked=q?.let{runCatching{AutoExperiment.proceeds(pos.qty,it.price)-pos.cost}.getOrNull()}
            Text(tr("ربح/خسارة تقديرية: ","Estimated P&L: ")+(marked?.let{autoMoney(it)}?:"—"),style=MaterialTheme.typography.labelSmall)
            if(!running)Text(tr("مركز ورقي معلق؛ أعد المراقبة بنفس العملة للإدارة.","Suspended paper position; resume with the same mint."),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.labelSmall)
            else OutlinedButton(onClick={pauseEntries=true;closeRequested=closeRequested+pos.mint},enabled=pos.mint !in closeRequested,modifier=Modifier.fillMaxWidth()){
                Text(if(pos.mint in closeRequested)tr("بانتظار سعر خروج صالح","Waiting for valid exit quote")else tr("طلب إغلاق ورقي","Request paper close"))
            }
        }
        OutlinedTextField(amount,{amount=it.take(20)},label={Text(tr("تجديد الرصيد الافتراضي USD","Virtual top-up USD"))},singleLine=true,modifier=Modifier.fillMaxWidth(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),enabled=!fundingBusy)
        val cents=try{BigDecimal(amount).movePointRight(2).longValueExact()}catch(_:Exception){0L}
        Button(onClick={
            fundingBusy=true;val id=UUID.randomUUID().toString()
            scope.launch{
                try{wallet=withContext(Dispatchers.IO){store.topup(id,cents);store.read()};amount=""}
                catch(e:CancellationException){throw e}catch(_:Exception){error=tr("تعذر تجديد الرصيد","Top-up failed")}
                finally{fundingBusy=false}
            }
        },enabled=wallet!=null&&!fundingBusy&&!running&&cents in 1..MAX_CENTS,modifier=Modifier.fillMaxWidth()){Text(tr("إضافة رصيد افتراضي","Add virtual funds"))}
    }}
    NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(tr("العملات المختارة (حد أقصى 2)","Selected mints (max 2)"),style=MaterialTheme.typography.titleMedium)
        OutlinedTextField(first,{first=it.trim().take(44)},singleLine=true,label={Text(tr("عقد العملة الأولى","First mint"))},enabled=!running,modifier=Modifier.fillMaxWidth())
        OutlinedTextField(second,{second=it.trim().take(44)},singleLine=true,label={Text(tr("عقد العملة الثانية (اختياري)","Second mint (optional)"))},enabled=!running,modifier=Modifier.fillMaxWidth())
        NexusAction(tr("اختيار من GMGN","Choose from GMGN"),Icons.Outlined.Search,openMarket,Modifier.fillMaxWidth(),!running,false)
        Row(Modifier.fillMaxWidth()){
            Text(tr("السماح بتجربة صفقات Codex الورقية","Enable Codex paper experiment"),modifier=Modifier.weight(1f))
            Switch(checked=codexMode,onCheckedChange={codexMode=it},enabled=!running)
        }
        if(codexMode)Text(tr("حد 5$ للمركز و5% من الرصيد الحر؛ تكاليف افتراضية 1% و0.5% لكل جهة. يعمل داخل الشاشة فقط.","Max $5 per position and 5% of free cash; simulated costs 1% and 0.5% per side. Foreground only."),style=MaterialTheme.typography.labelSmall)
        if(!canResume)Text(tr("أدرج جميع المراكز المعلقة وفعّل الوضع الورقي لاستئنافها.","Include all suspended positions and enable paper mode to resume."),color=MaterialTheme.colorScheme.error)
        if(codexMode)Row(Modifier.fillMaxWidth()){
            Text(tr("إيقاف الدخول الجديد (مع إدارة المراكز)","Pause new entries (manage positions)"),modifier=Modifier.weight(1f))
            Switch(checked=pauseEntries,onCheckedChange={pauseEntries=it})
        }
        if(advisorError.isNotBlank())Text(advisorError,color=MaterialTheme.colorScheme.error)
        if(advisorBusy)Text(tr("Codex يحلل الاستراتيجية؛ قد يتوقف تحديث السعر مؤقتاً.","Codex reviewing strategy; price refresh may pause."),style=MaterialTheme.typography.labelMedium)
        choices.forEach{(m,c)->Text(m.take(6)+"… · "+c.name+" · "+c.model,style=MaterialTheme.typography.labelSmall)}
        if(running)LinearProgressIndicator(Modifier.fillMaxWidth())
        NexusAction(if(running)tr("إيقاف المراقبة","Stop monitoring")else tr("بدء المراقبة التجريبية","Start research monitor"),if(running)Icons.Outlined.Close else Icons.Outlined.PlayArrow,{
            if(running)running=false else{
                prefs.edit().putString("first",first).putString("second",second).apply()
                latest=emptyMap();quotes=emptyMap();choices=emptyMap();closeRequested=emptySet();advisorError="";if(held.isNotEmpty())pauseEntries=true;chart.clear();error="";running=true
            }
        },Modifier.fillMaxWidth(),running||valid&&canResume&&state.connected&&wallet!=null&&!fundingBusy&&!advisorBusy)
        Text(tr("تحديث السعر: طلب واحد كل 3.5 ثوانٍ على الأقل بالإضافة لزمن الجلب، بالتناوب عند اختيار عملتين. التحليل كل 35 ثانية على الأقل لكل عملة. أوقف أي بوت يستخدم الحصة نفسها قبل البدء. لا تشغيل خلفي. الصفقات افتراضية عند تفعيل وضع Codex.","Price polling: one request at least 3.5s apart plus fetch time, alternating for two mints. Research sampling at least every 35s per mint. Stop other bots sharing this quota before starting. No background operation. Trades are simulated only when Codex mode is enabled."),style=MaterialTheme.typography.labelSmall)
        Text(tr("عمر السعر لدى المصدر غير معروف؛ العمر أدناه منذ الاستلام فقط.","Provider price age unknown; age below is since retrieval only."),style=MaterialTheme.typography.labelSmall)
        if(!running&&!state.connected)Text(tr("اربط جسر Termux لتفعيل المراقبة.","Pair Termux to enable monitoring."),color=MaterialTheme.colorScheme.error)
        else if(!running&&!valid)Text(tr("أدخل عقد سولانا صالحاً دون تكرار.","Enter a valid, distinct Solana mint."),style=MaterialTheme.typography.labelMedium)
        if(running)listOf(first,second).filter{it.isNotBlank()}.forEach{mint->
            val q=quotes[mint]
            val age=q?.let{quoteNow-it.retrieved}
            HorizontalDivider()
            Text(mint.take(8)+"…"+mint.takeLast(4),style=MaterialTheme.typography.labelMedium)
            Text(if(q==null||age==null||age !in 0L..15000L)tr("لا يوجد سعر حديث","No recent quote")else marketNumber(q.price),style=MaterialTheme.typography.titleLarge)
            if(q!=null&&age!=null&&age>=0)Text(tr("عمر الاستلام: ","Retrieval age: ")+(age/1000.0).let{String.format(Locale.US,"%.1f s",it)}+" · "+tr("زمن الجلب: ","Fetch: ")+(q.latency?.let{"$it ms"}?:"—"),style=MaterialTheme.typography.labelSmall)
        }
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        latest.values.forEach{r->
            HorizontalDivider()
            Text(r.mint.take(8)+"…"+r.mint.takeLast(4),style=MaterialTheme.typography.labelMedium)
            Text(r.action+" · "+autoReason(r.reason,arabic),style=MaterialTheme.typography.bodyMedium)
        }
    }}
    if(validSolanaMint(first)){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            listOf(first,second).filter{validSolanaMint(it)}.distinct().forEach{mint->FilterChip(selected=chart.mint==mint,onClick={chart.select(mint,chart.frame)},label={Text(mint.take(6)+"…")},modifier=Modifier.weight(1f))}
        }
        Row(Modifier.fillMaxWidth()){Text(tr("تحديث الشموع أثناء المراقبة","Refresh candles while monitoring"),modifier=Modifier.weight(1f));Switch(checked=chartEnabled,onCheckedChange={chartEnabled=it})}
        TradeChartView(chart,arabic,running,quoteNow,{chart.select(chart.mint,it)})
    }
    NexusSection(tr("آخر الصفقات المغلقة","Recent closed trades"),(wallet?.closed?:0).toString())
    wallet?.recent?.forEach{c->NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
        Text(c.mint.take(8)+"… · "+c.strategy,style=MaterialTheme.typography.titleMedium)
        Text(tr("صافي النتيجة: ","Net P&L: ")+autoMoney(c.proceeds-c.cost))
        Text(autoReason(c.reason,arabic)+" · "+java.text.SimpleDateFormat("MM-dd HH:mm:ss",Locale.US).format(java.util.Date(c.time)),style=MaterialTheme.typography.labelSmall)
    }}}
    NexusSection(tr("سجل القرارات","Decision journal"),(wallet?.count?:0).toString())
    wallet?.journal?.forEach{r->
        NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Surface(shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.primaryContainer){Text(r.action,modifier=Modifier.padding(8.dp),style=MaterialTheme.typography.labelMedium)}
                Column(Modifier.weight(1f)){Text(autoReason(r.reason,arabic),style=MaterialTheme.typography.titleMedium);Text(r.mint.take(8)+"…"+r.mint.takeLast(4)+" · "+java.text.SimpleDateFormat("HH:mm:ss",Locale.US).format(java.util.Date(r.time)),style=MaterialTheme.typography.labelSmall)}
            }
        }}
    }
    Text(tr("تجربة ورقية فقط. لا تعلّم ذاتي أو استراتيجية مثبتة. نموذج تعبئة مرجعي مبسط، لا ضمان للسيولة أو التنفيذ.","Paper experiment only; no self-training or proven strategy. Simplified reference fills, no depth or executability guarantee."),style=MaterialTheme.typography.labelSmall)
}
