package com.nexus.os

import java.util.UUID

fun main() {
    fun fact(space:String,kind:String,text:String,time:Long)=ProjectFact(UUID.randomUUID().toString(),space,kind,text,time)
    val a=fact("Nexus OS","DECISION","Termux Android builds",1)
    val b=fact("Nexus OS","FACT","Android charts",2)
    val duplicate=fact("Nexus OS","DECISION","termux  android builds",3)
    val other=fact("Other","FACT","Termux Android builds",4)
    val secret=fact("Nexus OS","FACT","Android password: example",5)
    val ar=fact("Nexus OS","LESSON","إصلاح الشموع باستخدام بيانات شراين",6)
    val rows=listOf(a,b,duplicate,other,secret,ar)
    val matches=AutomaticMemoryRules.ranked(rows,"Nexus OS","Termux Android builds")
    check(matches.map{it.fact}==listOf(duplicate,b))
    check(matches.first().matched==listOf("android","builds","termux"))
    check(AutomaticMemoryRules.ranked(rows,"Nexus OS","Android","FACT").map{it.fact}==listOf(b))
    check(AutomaticMemoryRules.ranked(rows,"Nexus OS","اصلاح الشموع").single().fact==ar)
    check(AutomaticMemoryRules.ranked(rows,"Nexus OS","/core Android").isEmpty())
    check(AutomaticMemoryRules.ranked(rows,"Nexus OS","API key").isEmpty())
    check(AutomaticMemoryRules.ranked(rows,"Nexus OS","Android","UNKNOWN").isEmpty())
    val reviewed=AutomaticMemoryRules.reviewContext(matches,"Nexus OS",setOf(b.id),"Review Android")
    check(reviewed.included==setOf(b.id)&&reviewed.omitted==0)
    check(reviewed.text.contains(b.text)&&!reviewed.text.contains(duplicate.text))
    check(AutomaticMemoryRules.reviewContext(matches,"Other",setOf(b.id),"Review Android").text.isEmpty())
    check(AutomaticMemoryRules.reviewContext(matches,"Nexus OS",setOf(b.id),"/core status").text.isEmpty())
    check(AutomaticMemoryRules.reviewContext(matches,"Nexus OS",setOf(b.id),"password: example").text.isEmpty())
    val full=AutomaticMemoryRules.reviewContext(matches,"Nexus OS",setOf(b.id),"x ".repeat(1995))
    check(full.text.isEmpty()&&full.omitted==1)
    val longRows=(1..4).map{fact("Nexus OS","FACT","Android "+("x ".repeat(285))+it,it.toLong())}
    val longMatches=AutomaticMemoryRules.ranked(longRows,"Nexus OS","Android")
    val packed=AutomaticMemoryRules.reviewContext(longMatches,"Nexus OS",longRows.map{it.id}.toSet(),"Android "+"z ".repeat(1400))
    check(packed.included.isNotEmpty()&&packed.omitted>0)
    check(AutomaticMemoryRules.appendContext("Android "+"z ".repeat(1400),packed.text)!!.length<=4000)
    check(longRows.filter{it.id in packed.included}.all{packed.text.contains(it.text)})
    println("Memory V2 smoke: 16 checks passed")
}
