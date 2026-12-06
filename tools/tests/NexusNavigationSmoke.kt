package com.nexus.os

/** Standalone JVM smoke tests: no Android runtime or network required. */
fun main() {
    val root = "home"
    var history = arrayListOf(root)
    history = NexusNavigation.push(history, "gmgn", root)
    history = NexusNavigation.push(history, "auto", root)
    history = NexusNavigation.push(history, "settings", root)
    check(history == listOf("home", "gmgn", "auto", "settings"))
    history = NexusNavigation.back(history, root)
    check(history.last() == "auto")
    history = NexusNavigation.back(history, root)
    check(history.last() == "gmgn")
    check(NexusNavigation.push(history, "gmgn", root) == history)
    check(NexusNavigation.push(history, root, root) == listOf(root))
    check(NexusNavigation.back(listOf(root), root) == listOf(root))
    check(NexusNavigation.back(emptyList(), root) == listOf(root))
    var tabs = arrayListOf("TERMINAL")
    tabs = NexusNavigation.push(tabs, "PORTFOLIO", "TERMINAL")
    tabs = NexusNavigation.push(tabs, "RISK", "TERMINAL")
    check(NexusNavigation.back(tabs, "TERMINAL").last() == "PORTFOLIO")
    repeat(100) { history = NexusNavigation.push(history, "route-$it", root) }
    check(history.size == 32 && history.first() == root && history.last() == "route-99")
    println("Navigation smoke checks passed")
}
