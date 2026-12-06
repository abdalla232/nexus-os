package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
    require(rows.length() in 1..count)
    require(chart.getInt("missing_count")==count-rows.length())
    fun validateRow(row:JSONObject,time:Long){
        require(row.getLong("time")==time)
        val o=row.getDouble("open");val h=row.getDouble("high");val l=row.getDouble("low");val c=row.getDouble("close")
        require(listOf(o,h,l,c).all{it.isFinite()&&it>0}&&l<=minOf(o,c)&&h>=maxOf(o,c))
        val volume=row.getDouble("volume_tokens")
        require(volume.isFinite()&&volume>=0)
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

@Composable internal fun ChatCandleCard(raw:String,arabic:Boolean){
    val event=remember(raw){validatedChatChart(raw)}?:return
    val chart=event.getJSONObject("data")
    val source=event.getString("source")
    val mint=event.getString("mint")
    val stamp=event.optLong("retrieved_ms",0)
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal=8.dp)){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(source+" · "+chart.getString("frame"),style=MaterialTheme.typography.titleMedium)
            Text(mint.take(8)+"…"+mint.takeLast(6),style=MaterialTheme.typography.labelMedium)
            Text(if(arabic)"لقطة محفوظة من الأداة، وليست بثاً مباشراً" else "Saved tool snapshot, not a live stream",style=MaterialTheme.typography.labelSmall)
            if(stamp>0) Text(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.US).format(java.util.Date(stamp)),style=MaterialTheme.typography.labelSmall)
            if(event.optBoolean("cached"))Text(if(arabic)"بيانات من الذاكرة المؤقتة" else "Cached data",style=MaterialTheme.typography.labelSmall)
            key(raw){AutoCandleChart(chart,arabic,null,providerSeries=source=="GMGN")}
        }
    }
}
