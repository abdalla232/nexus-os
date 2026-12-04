package com.nexus.os

fun main() {
    val m = "NEXUS_ACTION:"
    var count = 0
    fun checkDisplay(raw: String, expected: String, streaming: Boolean = false) {
        count++
        check(ChatPresentation.displayAnswer(raw, streaming) == expected) {
            "Display case " + count + " failed"
        }
    }
    fun unchanged(raw: String, streaming: Boolean = false) =
        checkDisplay(raw, raw, streaming)
    for (action in listOf("python_check", "tools_check", "workspace_check")) {
        checkDisplay("answer\n$m $action", "answer")
    }
    checkDisplay("answer\r\n$m tools_check \t\r\n", "answer")
    checkDisplay("$m python_check", "")
    unchanged("answer\n $m python_check")
    unchanged("answer\n$m  python_check")
    unchanged("answer\n${m}python_check")
    unchanged("answer\n$m\tpython_check")
    unchanged("answer\n$m unknown")
    unchanged("$m example\n$m tools_check")
    unchanged("$m tools_check\nanswer")
    unchanged("answer\n$m py")
    checkDisplay("answer\n$m py", "answer", true)
    checkDisplay("answer\nNEXUS_AC", "answer", true)
    unchanged("$m example\n$m py", true)
    unchanged("$m example\n$m tools_check", true)
    unchanged("answer\n$m unknown", true)
    unchanged("ordinary answer")
    unchanged("إجابة عربية")
    unchanged("")
    count++
    check(ChatPresentation.isCommand("  /check python")) { "Command detection failed" }
    count++
    check(!ChatPresentation.isCommand("explain /check python")) { "Ordinary text misclassified" }
    println("KOTLIN_CONTRACT_PASS " + count)
}
