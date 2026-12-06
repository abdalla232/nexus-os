package com.nexus.os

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

internal fun autoSecurity(j:JSONObject?,mint:String,now:Long):Boolean{
    if(j==null||j.optString("source")!="GMGN"||j.optString("action")!="security"||j.optString("address")!=mint||!j.optBoolean("identity_verified")||j.optBoolean("cached",true)||now-j.optLong("retrieved_ms") !in 0L..60000L)return false
    val m=j.optJSONObject("metrics")?:return false
    val concentration=m.optDouble("top_10_holder_rate",Double.NaN)
    return m.opt("renounced_mint")==true&&m.opt("renounced_freeze_account")==true&&m.optString("is_honeypot")=="no"&&concentration in 0.0..0.50&&m.opt("is_wash_trading")==false
}
