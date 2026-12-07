package com.nexus.os

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BASE58="123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
internal fun validSolanaMint(value:String):Boolean {
    if(value.length !in 32..44 || value.any{it !in BASE58})return false
    var number=BigInteger.ZERO
    for(c in value)number=number.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(BASE58.indexOf(c).toLong()))
    val byteLength=if(number==BigInteger.ZERO)0 else (number.bitLength()+7)/8
    return byteLength+value.takeWhile{it=='1'}.length==32
}
private fun JSONObject.number(key:String,positive:Boolean=false):Double? =
    if(!has(key)||isNull(key))null else optDouble(key,Double.NaN).takeIf{it.isFinite()&&(!positive||it>=0.0)}
private fun JSONObject.count(key:String):Long? =
    number(key,true)?.takeIf{it<=1e12&&it==kotlin.math.floor(it)}?.toLong()
private fun safeLabel(value:String):String=value.filter{!it.isISOControl()&&Character.getType(it)!=Character.FORMAT.toInt()}.take(64)
internal data class MemePool(val mint:String,val address:String,val name:String,val symbol:String,val dex:String,
    val quote:String,val usd:Double?,val liquidity:Double?,val marketCap:Double?,val fdv:Double?,
    val volume5:Double?,val volume1h:Double?,val volume24h:Double?,val change5:Double?,val change1h:Double?,
    val buys5:Long?,val sells5:Long?,val created:Long?,val logo:String?=null)
internal data class MemeSnapshot(val mint:String,val retrieved:Long,val pools:List<MemePool>)

internal fun parseMemePools(mint:String,raw:String,retrieved:Long):MemeSnapshot{
    require(validSolanaMint(mint))
    val a=JSONArray(raw);require(a.length()<=300){"Too many pools"}
    val rows=mutableListOf<MemePool>()
    for(i in 0 until a.length()){
        val p=a.optJSONObject(i)?:continue
        val base=p.optJSONObject("baseToken")?:continue
        if(p.optString("chainId")!="solana"||base.optString("address")!=mint)continue
        val address=p.optString("pairAddress");if(!validSolanaMint(address))continue
        val q=p.optJSONObject("quoteToken")
        val v=p.optJSONObject("volume");val change=p.optJSONObject("priceChange")
        val t=p.optJSONObject("txns")?.optJSONObject("m5")
        rows.add(MemePool(mint,address,safeLabel(base.optString("name")),safeLabel(base.optString("symbol")),
            safeLabel(p.optString("dexId")),safeLabel(q?.optString("symbol").orEmpty()),
            p.number("priceUsd",true)?.takeIf{it>0},p.optJSONObject("liquidity")?.number("usd",true),
            p.number("marketCap",true),p.number("fdv",true),v?.number("m5",true),v?.number("h1",true),v?.number("h24",true),
            change?.number("m5"),change?.number("h1"),t?.count("buys"),t?.count("sells"),
            p.number("pairCreatedAt",true)?.takeIf{it<=retrieved.toDouble()&&it>=1&&it==kotlin.math.floor(it)}?.toLong(),safeTokenLogo(p.optJSONObject("info")?.optString("imageUrl"),"DEX") ))
    }
    val unique=rows.distinctBy{it.address}.sortedWith(compareByDescending<MemePool>{it.liquidity?:-1.0}.thenBy{it.address}).take(8)
    return MemeSnapshot(mint,retrieved,unique)
}
internal suspend fun fetchMemeSnapshot(mint:String):MemeSnapshot=withContext(Dispatchers.IO){
    require(validSolanaMint(mint)){"Invalid Solana mint"}
    val c=URL("https://api.dexscreener.com/token-pairs/v1/solana/"+mint).openConnection() as HttpURLConnection
    try{
        c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=8000;c.readTimeout=10000
        c.setRequestProperty("Accept","application/json")
        val code=c.responseCode
        check(code==200){"Market API HTTP "+code}
        val out=ByteArrayOutputStream()
        c.inputStream.use{input->
            val buf=ByteArray(4096)
            while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=524288){"Response exceeds limit"};out.write(buf,0,n)}
        }
        parseMemePools(mint,out.toString("UTF-8"),System.currentTimeMillis())
    }finally{c.disconnect()}
}
internal data class PaperResult(val budget:Double,val entry:Double,val exit:Double,val costPct:Double,
    val quantity:Double,val received:Double,val pnl:Double,val returnPct:Double)
internal fun calculatePaper(budget:Double,entry:Double,exit:Double,costPct:Double):PaperResult{
    require(listOf(budget,entry,exit,costPct).all{it.isFinite()}&&budget in 0.01..1e7&&entry in 1e-18..1e12&&exit in 0.0..1e12&&costPct in 0.0..50.0)
    val f=costPct/100
    val quantity=budget*(1-f)/entry
    val received=quantity*exit*(1-f)
    val pnl=received-budget
    return PaperResult(budget,entry,exit,costPct,quantity,received,pnl,pnl/budget*100)
}
internal fun marketNumber(value:Double?):String{
    if(value==null||!value.isFinite())return "—"
    return if(value!=0.0&&kotlin.math.abs(value)<0.000001)String.format(Locale.US,"%.6g",value)
    else java.text.DecimalFormat("#,##0.########",java.text.DecimalFormatSymbols(Locale.US)).format(value)
}


internal fun compactMarketPrice(value: Double?): String {
    if (value == null || !value.isFinite()) return "—"
    if (value == 0.0) return "0"
    val decimal = java.math.BigDecimal.valueOf(value)
        .round(java.math.MathContext(6)).stripTrailingZeros()
    val magnitude = decimal.abs()
    val leadingZeros = magnitude.scale() - magnitude.precision()
    if (leadingZeros >= 5) {
        val count = leadingZeros.toString().map { "₀₁₂₃₄₅₆₇₈₉"[it.digitToInt()] }.joinToString("")
        val digits = magnitude.unscaledValue().toString().take(4)
        return (if (value < 0) "−" else "") + "0.0" + count + digits
    }
    return if (magnitude >= java.math.BigDecimal("1000000")) decimal.toEngineeringString() else decimal.toPlainString()
}
