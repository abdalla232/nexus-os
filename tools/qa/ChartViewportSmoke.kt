package com.nexus.os

fun main() {
    check(ChartViewport.fit(61,listOf(55,58,60))==10)
    check(ChartViewport.fit(61,listOf(0,60))==61)
    check(ChartViewport.fit(61,emptyList())==61)
    check(ChartViewport.fit(61,listOf(-1,61,40))==23)
    check(ChartViewport.left(61,10,0)==51)
    check(ChartViewport.left(61,10,99)==0)
    check(ChartViewport.zoom(61,61,2f)==30)
    check(ChartViewport.zoom(10,61,5f)==10)
    check(ChartViewport.zoom(20,61,Float.NaN)==20)
    val points=(0L..9L).map{it*1000 to (it+1).toDouble()}
    val ema=ChartViewport.ema(points,1000)
    check(ema.keys==setOf(8000L,9000L))
    check(ema[8000L]==5.0 && ema[9000L]==6.0)
    val separated=points+(12L..20L).map{it*1000 to 20.0}
    val restarted=ChartViewport.ema(separated,1000)
    check(restarted.keys==setOf(8000L,9000L,20000L))
    check(restarted[20000L]==20.0)
    check(ChartViewport.ema(points.take(8),1000).isEmpty())
    println("Chart viewport smoke: 14 checks passed")
}
