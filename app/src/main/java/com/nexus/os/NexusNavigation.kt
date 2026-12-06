package com.nexus.os

/** Bounded chronological navigation. No network calls or trading side effects. */
internal object NexusNavigation {
    fun push(history: List<String>, target: String, root: String): ArrayList<String> {
        val current = history.ifEmpty { listOf(root) }
        if(target == root) return arrayListOf(root)
        if(current.last() == target) return ArrayList(current)
        return ArrayList(listOf(root) + (current.drop(1) + target).takeLast(31))
    }
    fun back(history: List<String>, root: String): ArrayList<String> =
        ArrayList(history.dropLast(1).ifEmpty { listOf(root) })
}
