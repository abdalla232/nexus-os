package com.nexus.os
fun main(){
    val p=AutoEvidence("mint",100000,1.0,20000.0,50000.0,1000.0,20.0,10.0,800.0,200.0,false)
    val c=p.copy(time=135000,price=1.05,cap=52500.0,volume=1300.0)
    fun expect(prev:AutoEvidence?,cur:AutoEvidence,reason:String,now:Long=135000){check(AutoPolicy.evaluate(prev,cur,now).reason==reason){AutoPolicy.evaluate(prev,cur,now).toString()}}
    expect(null,c,"BASELINE")
    expect(p,c,"MOMENTUM_CANDIDATE")
    expect(p,c.copy(cached=true),"STALE_OR_CACHED")
    expect(p,c.copy(cap=null),"INCOMPLETE")
    expect(p,c.copy(buyUsd=200.0,sellUsd=800.0),"NO_ALIGNMENT")
    expect(p,c.copy(liquidity=10000.0),"LIQUIDITY_RISK")
    expect(p,c.copy(price=.95,buyUsd=200.0,sellUsd=800.0),"DEMAND_WEAKENING")
    expect(p,c,"STALE_OR_CACHED",now=130000)
    expect(p,c.copy(time=105000),"GAP",now=105000)
    println("9/9 policy cases passed")
}
