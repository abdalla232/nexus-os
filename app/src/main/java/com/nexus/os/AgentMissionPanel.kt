package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext

internal data class TokenMissionCommand(val mint:String,val goal:String)
internal fun tokenMissionCommand(prompt:String):TokenMissionCommand?{
    val text=prompt.trim()
    val address="[1-9A-HJ-NP-Za-km-z]{32,44}"
    if(Regex(address).matches(text)&&validSolanaMint(text))return TokenMissionCommand(text,"observe")
    val match=Regex("""(?i)^(\/observe|\/paper|راقب|حلل|حلّل|تداول ورقيا|تداول ورقياً|تداول ورقيًا)\s+($address)$""").matchEntire(text)?:return null
    val mint=match.groupValues[2]
    if(!validSolanaMint(mint))return null
    return TokenMissionCommand(mint,if(match.groupValues[1].lowercase().let{it=="/paper"||it.startsWith("تداول")})"paper"else "observe")
}

private fun quoteNumber(obj:JSONObject?,key:String):String{
    val value=obj?.optDouble(key,Double.NaN)?:Double.NaN
    return if(value.isFinite())BigDecimal.valueOf(value).round(MathContext(8)).stripTrailingZeros().toPlainString()else "—"
}

@Composable
internal fun QuoteObservationCard(data:JSONObject,arabic:Boolean,active:Boolean){
    fun tr(a:String,b:String)=if(arabic)a else b
    val sample=data.optJSONObject("latest")
    val now=System.currentTimeMillis()
    val fresh=active&&sample!=null&&now-sample.optLong("observed_ms") in 0L..15000L&&data.isNull("error")
    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(tr("رصد مجمع بعملة تسعير مختلفة","Alternate quote pool observation"),style=MaterialTheme.typography.titleMedium)
            Text(tr("مراقبة فقط · تنفيذ الصفقات معطل","Observation only · execution disabled"),color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelMedium)
            Text(tr("عنوان عملة التسعير المتحقق منها","Verified quote mint"),style=MaterialTheme.typography.labelSmall)
            TechnicalText(data.optString("quote_mint"))
            Text(tr("نسبة احتياطي التسعير إلى العملة","Quote reserve / base token"),style=MaterialTheme.typography.labelSmall)
            TechnicalText(quoteNumber(sample,"quote_per_token"),style=MaterialTheme.typography.headlineSmall)
            Text(if(fresh)tr("عينة احتياطيات حديثة، وليست سعر تنفيذ","Recent reserve sample, not execution price")else tr("آخر عينة محفوظة أو غير متاحة","Last stored sample or unavailable"),style=MaterialTheme.typography.labelSmall)
            Text(tr("عدد عينات المجمع: ","Pool samples: ")+data.optInt("sample_count"),style=MaterialTheme.typography.bodyMedium)
            Text(tr("احتياطي العملة: ","Base reserve: ")+quoteNumber(sample,"base_reserve"))
            Text(tr("احتياطي التسعير: ","Quote reserve: ")+quoteNumber(sample,"quote_reserve"))
            if(!data.isNull("error"))TechnicalText(data.optString("error"))
            val chart=data.optJSONObject("chart")
            if(chart!=null&&chart.optJSONArray("candles")?.length()!=0){
                HorizontalDivider()
                Text(tr("شموع GMGN · 30 ثانية","GMGN candles · 30s"),style=MaterialTheme.typography.titleSmall)
                Text(tr("سلسلة سعر العملة من GMGN؛ ليست بالضرورة شموع هذا المجمع أو وحدات التسعير أعلاه.","GMGN token price series; not necessarily this pool or the quote units above."),style=MaterialTheme.typography.bodySmall)
                AutoCandleChart(chart,arabic,null,providerSeries=true)
            }
            if(!data.isNull("chart_error"))TechnicalText(data.optString("chart_error"))
        }
    }
}

@Composable
internal fun AgentMissionCard(snapshot:JSONObject,arabic:Boolean,busy:Boolean,onStop:()->Unit){
    fun tr(a:String,b:String)=if(arabic)a else b
    val active=snapshot.optBoolean("active")
    val mission=snapshot.optJSONObject("mission")
    val report=mission?.optJSONObject("summary")
    val failure=snapshot.optJSONObject("failure")?:report?.optJSONObject("failure")
    val monitor=snapshot.optJSONArray("monitors")?.optJSONObject(0)
    val quote=snapshot.optJSONObject("quote_monitor")?:report?.optJSONObject("quote_observation")
    val social=monitor?.optJSONObject("social")?:quote?.optJSONObject("social")
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Trading Agent",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
            TechnicalText(snapshot.optString("stream_state","UNKNOWN"))
            Text(tr("فحص الأمان: ","Security: ")+(mission?.optJSONObject("security")?.optString("state")?:"UNKNOWN"))
            failure?.let{Text(tr("سبب التوقف: ","Failure: ")+it.optString("code"),color=MaterialTheme.colorScheme.error)}
            if(quote!=null)QuoteObservationCard(quote,arabic,active)
            else if(monitor!=null){
                Text(tr("سعر الشموع المرصودة · SOL/token","Observed candle price · SOL/token"),style=MaterialTheme.typography.labelMedium)
                val chart=monitor.optJSONObject("chart")
                val candle=chart?.optJSONObject("forming")?:chart?.optJSONArray("candles")?.let{if(it.length()>0)it.optJSONObject(it.length()-1)else null}
                TechnicalText(quoteNumber(candle,"close"),style=MaterialTheme.typography.headlineSmall)
                Text(tr("صفقات النافذة المرصودة: ","Observed window trades: ")+(monitor.optJSONObject("evidence")?.optInt("n")?:0))
                val idea=monitor.optJSONObject("trade_setup")
                if(chart!=null)AutoCandleChart(chart,arabic,null,idea)
                if(idea?.optString("state")=="CONDITIONAL"&&active){
                    Text(tr("فرضية بحثية مشروطة","Conditional research scenario"))
                    TechnicalText(tr("دخول: ","Entry: ")+quoteNumber(idea,"entry_low")+" – "+quoteNumber(idea,"entry_high"))
                    TechnicalText(tr("إلغاء: ","Invalidation: ")+quoteNumber(idea,"invalidation"))
                    TechnicalText(tr("هدف مرصود: ","Observed target: ")+quoteNumber(idea,"target"))
                }
            }else Text(tr("بانتظار بيانات المصدر أو تقرير المهمة","Waiting for source data or mission report"))
            social?.let{
                HorizontalDivider()
                Text(tr("الرصد الاجتماعي","Social observation"),style=MaterialTheme.typography.titleSmall)
                TechnicalText(it.optString("interest","UNKNOWN")+" · "+it.optString("reason"))
                val evidence=it.optJSONObject("evidence")
                val profile=evidence?.optJSONObject("author_profile")
                if(profile!=null)TechnicalText("@"+profile.optString("handle")+" · "+profile.optString("verification","UNKNOWN"))
                Text(tr("التفاعلات / دقيقة: ","Interactions/min: ")+quoteNumber(it,"interactions_per_minute"))
            }
            if(report!=null)Text(tr("تقرير محفوظ · الصفقات المرصودة: ","Saved report · observed trades: ")+report.optInt("observed_trades"))
            if(active)OutlinedButton(onClick=onStop,enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(tr("إيقاف المهمة","Stop mission"))}
        }
    }
}
