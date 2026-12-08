package com.nexus.os
fun main() {
    val raw = "اقتراح محلي\nNEXUS_ACTION: python_check"
    check(ChatPresentation.displayAnswer(raw) == "اقتراح محلي")
    check(ChatPresentation.displayAnswer("hello\nNEXUS_ACT", true) == "hello")
    check(ChatPresentation.displayAnswer("hello\nNEXUS_ACT") == "hello\nNEXUS_ACT")
    check(ChatPresentation.displayAnswer("NEXUS_ACTION: arbitrary") == "NEXUS_ACTION: arbitrary")
    check(ChatPresentation.isCommand("/check python"))
    check(!ChatPresentation.isCommand("افحص Python"))
    check(ChatPresentation.splitAtChart("beforeafter",6)==("before" to "after"))
    check(ChatPresentation.splitAtChart("analysis",0)==("" to "analysis"))
    check(ChatPresentation.splitAtChart("analysis",99)==("analysis" to ""))
    check(ChatPresentation.splitAtChart("analysis",-1)==("" to "analysis"))
    check(ChatPresentation.splitAtChart("A😀B",2)==("A" to "😀B"))
    check(ChatPresentation.splitAtChart("قبلبعد",3)==("قبل" to "بعد"))
    check(ChatPresentation.splitAtChart(ChatPresentation.displayAnswer("beforeafter\nNEXUS_ACTION: python_check"),6)==("before" to "after"))
    println("Nexus chat presentation smoke PASS")
}
