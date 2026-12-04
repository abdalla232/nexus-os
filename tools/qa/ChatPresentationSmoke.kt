package com.nexus.os
fun main() {
    val raw = "اقتراح محلي\nNEXUS_ACTION: python_check"
    check(ChatPresentation.displayAnswer(raw) == "اقتراح محلي")
    check(ChatPresentation.displayAnswer("hello\nNEXUS_ACT", true) == "hello")
    check(ChatPresentation.displayAnswer("hello\nNEXUS_ACT") == "hello\nNEXUS_ACT")
    check(ChatPresentation.displayAnswer("NEXUS_ACTION: arbitrary") == "NEXUS_ACTION: arbitrary")
    check(ChatPresentation.isCommand("/check python"))
    check(!ChatPresentation.isCommand("افحص Python"))
    println("Nexus chat presentation smoke PASS")
}
