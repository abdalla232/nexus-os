package com.nexus.os

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class AutoStrategyChoice(val name:String,val model:String,val sample:Long)
internal fun evidenceJson(e:AutoEvidence)=JSONObject().apply{
    put("time",e.time);put("price",e.price?:JSONObject.NULL);put("liquidity",e.liquidity?:JSONObject.NULL)
    put("cap",e.cap?:JSONObject.NULL);put("volume",e.volume?:JSONObject.NULL)
    put("buys",e.buys?:JSONObject.NULL);put("sells",e.sells?:JSONObject.NULL)
    put("buy_usd",e.buyUsd?:JSONObject.NULL);put("sell_usd",e.sellUsd?:JSONObject.NULL)
}
internal suspend fun autoAdvisor(token:String,p:AutoEvidence,c:AutoEvidence):AutoStrategyChoice=withContext(Dispatchers.IO){
    require(p.mint==c.mint&&!p.cached&&!c.cached)
    val conn=URL("http://127.0.0.1:18765/auto/advisor").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try{
        conn.instanceFollowRedirects=false;conn.useCaches=false;conn.connectTimeout=3000;conn.readTimeout=110000
        conn.requestMethod="POST";conn.doOutput=true;conn.setRequestProperty("Authorization","Bearer "+token)
        conn.setRequestProperty("Content-Type","application/json")
        val raw=JSONObject().put("approved",true).put("mint",c.mint).put("previous",evidenceJson(p)).put("current",evidenceJson(c)).toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(raw.size);conn.outputStream.use{it.write(raw)}
        val code=conn.responseCode;val out=ByteArrayOutputStream()
        (if(code==200)conn.inputStream else conn.errorStream)?.use{input->
            val buf=ByteArray(1024)
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=4096);out.write(buf,0,n)}
        }
        val j=JSONObject(out.toString("UTF-8"))
        if(code!=200)throw GmgnFailure(j.optString("error","AUTO_ADVISOR_UNAVAILABLE"),0,"")
        val s=j.getString("strategy")
        check(s in setOf("MOMENTUM","FLOW","WAIT")&&j.getString("mode")=="PAPER_ONLY"&&j.getLong("sample_ms")==c.time)
        AutoStrategyChoice(s,j.optString("model").take(100),c.time)
    }finally{conn.disconnect()}
}

internal object AutoExperiment{
    const val VERSION="codex-experiment-0.1"
    private val mc=MathContext.DECIMAL128
    private val fee=BigDecimal("0.99")
    private val buy=BigDecimal("1.005")
    private val sell=BigDecimal("0.995")
    fun fresh(e:AutoEvidence,now:Long)=!e.cached&&now-e.time in 0L..2000L&&e.price?.let{it.isFinite()&&it>0}==true
    fun entry(strategy:String,p:AutoEvidence?,c:AutoEvidence,now:Long):Boolean{
        if(!fresh(c,now)||p==null||p.cached||p.mint!=c.mint||c.time-p.time !in 15000L..90000L)return false
        if(strategy=="MOMENTUM")return AutoPolicy.evaluate(p,c,now).action=="WATCH_ENTRY"
        if(strategy!="FLOW")return false
        val v=listOf(p.price,p.liquidity,p.cap,p.volume,c.price,c.liquidity,c.cap,c.volume,c.buys,c.sells,c.buyUsd,c.sellUsd)
        if(v.any{it==null||!it.isFinite()||it<0})return false
        val previousPrice=p.price!!;val previousLiquidity=p.liquidity!!;val previousCap=p.cap!!;val previousVolume=p.volume!!
        val currentPrice=c.price!!;val currentLiquidity=c.liquidity!!;val currentCap=c.cap!!;val currentVolume=c.volume!!
        val change=currentPrice/previousPrice-1
        val count=c.buys!!+c.sells!!;val usd=c.buyUsd!!+c.sellUsd!!
        return minOf(previousPrice,previousLiquidity,previousCap,previousVolume)>0&&currentLiquidity>=maxOf(10000.0,previousLiquidity)&&currentCap>previousCap&&
            currentVolume/previousVolume>=1.05&&change in .005..0.08&&count>=10&&usd>0&&c.buys/count>=.65&&c.buyUsd/usd>=.65
    }
    fun security(j:JSONObject?,mint:String,now:Long):Boolean{
        if(j==null||j.optString("source")!="GMGN"||j.optString("action")!="security"||j.optString("address")!=mint||!j.optBoolean("identity_verified")||j.optBoolean("cached",true)||now-j.optLong("retrieved_ms") !in 0L..60000L)return false
        val m=j.optJSONObject("metrics")?:return false
        val concentration=m.optDouble("top_10_holder_rate",Double.NaN)
        return m.opt("renounced_mint")==true&&m.opt("renounced_freeze_account")==true&&m.optString("is_honeypot")=="no"&&concentration in 0.0..0.50&&m.opt("is_wash_trading")==false
    }
    fun budget(cash:Long,funding:Long,realized:Long,open:Int):Long{
        if(cash<0||funding<=0||realized<=-(funding/20)||open !in 0..1)return 0
        return minOf(500L,cash/20).takeIf{it>=100}?:0
    }
    fun quantity(cents:Long,price:Double):String{
        require(cents in 1..500&&price.isFinite()&&price>0)
        return BigDecimal.valueOf(cents).multiply(fee,mc).divide(BigDecimal.valueOf(price).multiply(buy,mc),mc).toPlainString()
    }
    fun proceeds(quantity:String,price:Double):Long{
        require(price.isFinite()&&price>0)
        val q=BigDecimal(quantity);require(q.signum()>0)
        return q.multiply(BigDecimal.valueOf(price),mc).multiply(sell,mc).multiply(fee,mc).setScale(0,RoundingMode.DOWN).longValueExact().also{require(it in 0..100000000L)}
    }
    fun exit(entry:Double,p:AutoEvidence?,c:AutoEvidence,now:Long):String?{
        if(!fresh(c,now))return null
        if(c.price!!/entry<=.92)return "PRICE_STOP"
        val baseline=AutoPolicy.evaluate(p,c,now)
        return when(baseline.action){"REJECT"->"LIQUIDITY_RISK";"WATCH_EXIT"->"DEMAND_WEAKENING";else->null}
    }
}
