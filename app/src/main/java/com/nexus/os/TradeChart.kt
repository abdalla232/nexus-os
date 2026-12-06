package com.nexus.os

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlinx.coroutines.ensureActive

internal val TradeFrames=linkedMapOf("30s" to 30000L,"1m" to 60000L,"5m" to 300000L,"15m" to 900000L,"1h" to 3600000L)
internal data class SampleCandle(val bucket:Long,val open:Double,val high:Double,val low:Double,val close:Double,val retrieved:Long)
internal class TradeChartState{
    var mint by mutableStateOf(""); private set
    var frame by mutableStateOf("30s"); private set
    var candles by mutableStateOf<JSONObject?>(null); private set
    var estimate by mutableStateOf<SampleCandle?>(null); private set
    var error by mutableStateOf("")
    var lastAttempt=0L
    fun select(address:String,timeframe:String){
        require(timeframe in TradeFrames)
        if(mint!=address||frame!=timeframe){
            mint=address;frame=timeframe;candles=null;estimate=null;lastAttempt=0L;error=""
        }
    }
    fun clear(){candles=null;estimate=null;lastAttempt=0L;error=""}
    fun quote(address:String,price:Double,retrieved:Long,now:Long){
        if(address!=mint||!price.isFinite()||price<=0||now-retrieved !in 0L..10000L)return
        val step=TradeFrames.getValue(frame);val bucket=retrieved/step*step
        val old=estimate
        if(old!=null&&retrieved<=old.retrieved)return
        estimate=if(old==null||old.bucket!=bucket)SampleCandle(bucket,price,price,price,price,retrieved)
            else old.copy(high=maxOf(old.high,price),low=minOf(old.low,price),close=price,retrieved=retrieved)
    }
    fun accept(address:String,timeframe:String,result:JSONObject){
        if(mint==address&&frame==timeframe&&result.optString("source")=="GMGN"&&result.optString("action")=="candles"&&result.optString("address")==address&&result.optString("frame")==timeframe&&result.has("candles")){
            candles=result;error=""
        }
    }
    fun due(now:Long)=lastAttempt==0L||now-lastAttempt>=30000L
}
internal suspend fun refreshTradeCandles(state:TradeChartState,token:String,arabic:Boolean){
    val mint=state.mint;val frame=state.frame
    if(!validSolanaMint(mint))return
    state.lastAttempt=android.os.SystemClock.elapsedRealtime()
    try{
        val j=gmgnRequest(token,"read",JSONObject().put("action","candles").put("address",mint).put("frame",frame).put("approved",true))
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        state.accept(mint,frame,j)
    }catch(e:kotlinx.coroutines.CancellationException){throw e}
    catch(e:Exception){
        if(state.mint==mint&&state.frame==frame)state.error=gmgnMessage(e,arabic)
        if(e is GmgnFailure&&e.code in setOf("GMGN_RATE_LIMIT","GMGN_AUTH","GMGN_DISABLED","GUARDIAN_PAUSED","unauthorized"))throw e
    }
}
@Composable internal fun TradeChartView(chart:TradeChartState,arabic:Boolean,active:Boolean,now:Long,onFrame:(String)->Unit,entry:Double?=null){
    fun tr(a:String,b:String)=if(arabic)a else b
    NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        ModuleHeading("trading",tr("شارت التداول","Trading chart"),"GMGN · "+tr("السعر بالدولار","USD price"),Icons.Outlined.ShowChart)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            TradeFrames.keys.forEach{f->FilterChip(selected=chart.frame==f,onClick={onFrame(f)},label={Text(f)})}
        }
        val q=chart.estimate?.takeIf{active&&now-it.retrieved in 0L..15000L}
        Text(q?.let{marketNumber(it.close)}?:"—",style=MaterialTheme.typography.headlineMedium)
        Text(if(q==null)tr("لا يوجد سعر مستلم حديث","No recent received quote")else tr("سعر مرجعي · عمر المصدر غير معروف","Reference price · provider age unknown"),style=MaterialTheme.typography.labelSmall)
        chart.candles?.let{r->
            MarketChart(r,arabic,q,entry)
            val age=now-r.optLong("retrieved_ms")
            Text(tr("عمر لقطة الشموع: ","Candle retrieval age: ")+if(age>=0)(age/1000).toString()+" s" else "—",style=MaterialTheme.typography.labelSmall)
        }?:Text(tr("لا توجد شموع محملة. شغّل المراقبة.","No candles loaded. Start monitoring."),style=MaterialTheme.typography.bodyMedium)
        if(q!=null)Text(tr("الشمعة الشفافة تقديرية من الأسعار المستلمة؛ لا حجم تداول مختلق. تستبدلها الشمعة الرسمية عند توفرها.","Translucent candle estimates received samples; no fabricated volume. Official candles supersede it when available."),style=MaterialTheme.typography.labelSmall)
        if(chart.error.isNotBlank())Text(chart.error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
    }}
}
