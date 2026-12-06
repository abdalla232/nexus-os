package com.nexus.os
fun main(){
    val now=1000000L
    val p=AutoEvidence("mint",now-35000,1.0,20000.0,30000.0,1000.0,12.0,8.0,600.0,400.0,false)
    val c=p.copy(time=now,price=1.04,cap=31200.0,volume=1200.0,buys=15.0,sells=5.0,buyUsd=750.0,sellUsd=250.0)
    val checks=listOf(
        AutoExperiment.entry("MOMENTUM",p,c,now),
        AutoExperiment.entry("FLOW",p,c,now),
        !AutoExperiment.entry("WAIT",p,c,now),
        !AutoExperiment.entry("FLOW",p,c.copy(cached=true),now),
        !AutoExperiment.entry("FLOW",p.copy(cached=true),c,now),
        !AutoExperiment.entry("MOMENTUM",p,c,now+2001),
        !AutoExperiment.entry("FLOW",p,c.copy(time=now+1),now),
        !AutoExperiment.entry("FLOW",p,c.copy(buyUsd=null),now),
        !AutoExperiment.entry("FLOW",p,c.copy(sellUsd=2000.0),now),
        !AutoExperiment.entry("FLOW",p,c.copy(liquidity=9000.0),now),
        !AutoExperiment.entry("FLOW",p.copy(time=now-91000),c,now),
        AutoExperiment.budget(10000,10000,0,0)==500L,
        AutoExperiment.budget(5000,10000,0,1)==250L,
        AutoExperiment.budget(10000,10000,-500,0)==0L,
        AutoExperiment.budget(10000,10000,0,2)==0L,
        AutoExperiment.budget(1999,10000,0,0)==0L,
        AutoExperiment.proceeds(AutoExperiment.quantity(500,1.0),1.0)==485L,
        AutoExperiment.proceeds(AutoExperiment.quantity(500,1.0),1.15)==557L,
        AutoExperiment.exit(1.0,null,c.copy(price=.91),now)=="PRICE_STOP",
        AutoExperiment.exit(1.0,null,c.copy(price=.91,cached=true),now)==null,
        AutoExperiment.exit(1.0,p,c.copy(liquidity=9000.0),now)=="LIQUIDITY_RISK",
        AutoExperiment.exit(1.0,p,c,now)==null
    )
    checks.forEachIndexed{i,v->check(v){"Case ${i+1} failed"}}
    println("${checks.size} pure Kotlin cases passed")
}
