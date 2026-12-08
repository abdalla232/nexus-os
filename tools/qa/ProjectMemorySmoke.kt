package com.nexus.os
import java.util.UUID

fun main() {
    fun fact(space:String, text:String, time:Long=1, kind:String="FACT") =
        ProjectFact(UUID.randomUUID().toString(),space,kind,text,time)
    val a=fact("Nexus OS","Use Termux",1,"DECISION")
    val b=fact("Other","Do not expose",2)
    val c=fact("Nexus OS","واجهة عربية",3)
    val rows=listOf(a,b,c)
    check(rows.all(ProjectMemoryRules::validFact))
    check(!ProjectMemoryRules.validWorkspace("../other"))
    check(!ProjectMemoryRules.validWorkspace(" "))
    check(!ProjectMemoryRules.validFact(a.copy(text="")))
    check(!ProjectMemoryRules.validFact(a.copy(text="x".repeat(601))))
    check(!ProjectMemoryRules.validFact(a.copy(kind="UNKNOWN")))
    check(!ProjectMemoryRules.validFact(a.copy(id="invalid")))
    check(ProjectMemoryRules.search(rows,"Nexus OS","termux")==listOf(a))
    check(ProjectMemoryRules.search(rows,"Nexus OS","عربية")==listOf(c))
    check(ProjectMemoryRules.search(rows,"Nexus OS","")==listOf(c,a))
    val context=ProjectMemoryRules.context(rows,"Nexus OS",setOf(a.id,b.id,c.id))
    check(context.contains("Use Termux")&&context.contains("واجهة عربية")&&!context.contains("Do not expose"))
    check(ProjectMemoryRules.context(rows,"Nexus OS",setOf(b.id)).isEmpty())
    check(ProjectMemoryRules.context(rows,"Nexus OS",emptySet()).isEmpty())
    val large=(1..7).map{fact("Nexus OS","x".repeat(600),it.toLong())}
    val limited=ProjectMemoryRules.context(large,"Nexus OS",large.map{it.id}.toSet())
    check(limited.length<=ProjectMemoryRules.MAX_CONTEXT)
    check(Regex("\\[FACT\\]").findAll(limited).count() in 1..4)
    println("Nexus project memory smoke: 15 checks passed")
}
