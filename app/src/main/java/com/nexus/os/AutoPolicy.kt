package com.nexus.os

// Experimental research baseline, never a live order or fill.
internal data class AutoEvidence(
    val mint:String,val time:Long,val price:Double?,val liquidity:Double?,
    val cap:Double?,val volume:Double?,val buys:Double?,val sells:Double?,
    val buyUsd:Double?,val sellUsd:Double?,val cached:Boolean
)
internal data class AutoDecision(val action:String,val reason:String)
internal object AutoPolicy {
    const val VERSION="research-0.1"
    fun evaluate(previous:AutoEvidence?,current:AutoEvidence,now:Long):AutoDecision{
        fun wait(reason:String)=AutoDecision("WAIT",reason)
        if(current.cached||now-current.time !in 0L..30_000L)return wait("STALE_OR_CACHED")
        val p=previous?:return wait("BASELINE")
        if(p.mint!=current.mint||current.time-p.time !in 15_000L..90_000L)return wait("GAP")
        val values=listOf(p.price,p.liquidity,p.cap,p.volume,current.price,current.liquidity,current.cap,current.volume,
            current.buys,current.sells,current.buyUsd,current.sellUsd)
        if(values.any{it==null||!it.isFinite()||it<0})return wait("INCOMPLETE")
        val price=p.price!!;val liquidity=p.liquidity!!;val cap=p.cap!!;val volume=p.volume!!
        if(minOf(price,liquidity,cap,volume,current.price!!,current.liquidity!!,current.cap!!)<=0)return wait("INVALID")
        val tradeCount=current.buys!!+current.sells!!
        val usd=current.buyUsd!!+current.sellUsd!!
        if(tradeCount<10||usd<=0)return wait("LOW_ACTIVITY")
        // Rolling 5m windows overlap; this is descriptive, not independent trade flow.
        val priceChange=current.price/price-1
        val liqChange=current.liquidity/liquidity-1
        val capChange=current.cap/cap-1
        val volChange=current.volume!!/volume-1
        if(liqChange<=-0.10||current.liquidity<10_000)return AutoDecision("REJECT","LIQUIDITY_RISK")
        if(priceChange<=-0.02&&current.sellUsd>current.buyUsd)return AutoDecision("WATCH_EXIT","DEMAND_WEAKENING")
        if(priceChange in 0.02..0.15&&liqChange>=0&&capChange>0&&volChange>=0.15&&
            current.buys/tradeCount>=0.60&&current.buyUsd/usd>=0.60)
            return AutoDecision("WATCH_ENTRY","MOMENTUM_CANDIDATE")
        return wait("NO_ALIGNMENT")
    }
}
