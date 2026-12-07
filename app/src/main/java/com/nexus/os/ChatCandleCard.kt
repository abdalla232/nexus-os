package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** Only bounded chart events from the local authenticated bridge. No model text parsing. */
internal fun validatedChatChart(raw:String):JSONObject? = runCatching {
    require(raw.length in 1..24000)
    val event=JSONObject(raw)
    require(event.optString("type")=="chart")
    val source=event.getString("source")
    require(source=="GMGN"||source=="SHRINE")
    require(validSolanaMint(event.getString("mint")))
    val chart=event.getJSONObject("data")
    val step=chart.getLong("step_ms")
    val frames=if(source=="SHRINE")mapOf("1s" to 1000L,"5s" to 5000L,"15s" to 15000L,"30s" to 30000L)
        else mapOf("30s" to 30000L,"1m" to 60000L,"5m" to 300000L,"15m" to 900000L,"1h" to 3600000L,"4h" to 14400000L,"1d" to 86400000L)
    require(frames[chart.getString("frame")]==step)
    val count=chart.getInt("expected_count")
    require(count in 1..60)
    val start=chart.getLong("window_start_ms")
    val end=chart.getLong("window_end_ms")
    require(start>0&&end-start==count*step)
    val rows=chart.getJSONArray("candles")
    require(rows.length() in 0..count && (rows.length()>0 || source=="SHRINE"&&chart.optJSONObject("forming")!=null))
    val nativeQuote=chart.optString("volume_unit")=="NATIVE_QUOTE_OBSERVED_ONLY"
    if(nativeQuote)require(source=="SHRINE"&&validSolanaMint(chart.getString("quote_mint")))
    require(chart.getInt("missing_count")==count-rows.length())
    fun validateRow(row:JSONObject,time:Long){
        require(row.getLong("time")==time)
        val o=row.getDouble("open");val h=row.getDouble("high");val l=row.getDouble("low");val c=row.getDouble("close")
        require(listOf(o,h,l,c).all{it.isFinite()&&it>0}&&l<=minOf(o,c)&&h>=maxOf(o,c))
        if(nativeQuote){
            require(row.getString("origin") in setOf("HISTORY","OBSERVED","MIXED"))
            require(row.getInt("observed_seconds") in 1..(step/1000).toInt())
            for(k in listOf("volume_quote","provider_volume"))if(row.has(k)){
                val volume=row.getDouble(k);require(volume.isFinite()&&volume>=0)
            }
        }else{
            val volume=row.getDouble("volume_tokens")
            require(volume.isFinite()&&volume>=0)
        }
    }
    var previous=start-step
    for(i in 0 until rows.length()){
        val row=rows.getJSONObject(i);val t=row.getLong("time")
        require(t>=start&&t<end&&t>previous&&(t-start)%step==0L)
        validateRow(row,t);previous=t
    }
    chart.optJSONObject("forming")?.let{require(source=="SHRINE");validateRow(it,end)}
    event
}.getOrNull()

@Composable internal fun ChatCandleCard(raw:String,arabic:Boolean,compact:Boolean=false){
    val event=remember(raw){validatedChatChart(raw)}?:return
    val chart=event.getJSONObject("data")
    val source=event.getString("source")
    val mint=event.getString("mint")
    val stamp=event.optLong("retrieved_ms",0)
    var expanded by remember(raw){mutableStateOf(false)}
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal=if(compact)0.dp else 8.dp)){
        Column(Modifier.padding(if(compact)6.dp else 10.dp),verticalArrangement=Arrangement.spacedBy(if(compact)3.dp else 6.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){
                    Text(source+" · "+chart.getString("frame")+" · "+mint.take(6)+"…"+mint.takeLast(4),style=MaterialTheme.typography.labelMedium)
                    Text((if(arabic)"لقطة محفوظة" else "Saved snapshot")+(if(event.optBoolean("cached"))" · "+(if(arabic)"مخزنة" else "Cached")else ""),style=MaterialTheme.typography.labelSmall)
                    if(stamp>0)Text(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.US).format(java.util.Date(stamp)),style=MaterialTheme.typography.labelSmall)
                }
                if(compact)TextButton(onClick={expanded=!expanded},contentPadding=PaddingValues(horizontal=6.dp)){
                    Text(if(expanded){if(arabic)"تصغير"else "Smaller"}else{if(arabic)"تكبير"else "Larger"},style=MaterialTheme.typography.labelSmall)
                }
            }
            key(raw){AutoCandleChart(chart,arabic,null,providerSeries=source=="GMGN",compact=compact&&!expanded)}
        }
    }
}
