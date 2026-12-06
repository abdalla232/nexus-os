package com.nexus.os
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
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
