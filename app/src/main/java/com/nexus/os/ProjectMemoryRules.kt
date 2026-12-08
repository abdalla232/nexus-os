package com.nexus.os

import java.util.UUID

/** Owner-authored facts only. No automatic ingestion, execution, or market memory. */
internal data class ProjectFact(
    val id: String, val workspace: String, val kind: String,
    val text: String, val updatedMs: Long
)
internal object ProjectMemoryRules {
    val kinds = listOf("FACT", "DECISION", "LESSON", "PREFERENCE")
    const val MAX_FACTS = 100
    const val MAX_TEXT = 600
    const val MAX_CONTEXT = 2400
    fun validWorkspace(value: String): Boolean =
        value.length in 1..40 && value == value.trim() &&
            value.all { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
    fun validFact(fact: ProjectFact): Boolean =
        runCatching { UUID.fromString(fact.id).toString() == fact.id }.getOrDefault(false) &&
            validWorkspace(fact.workspace) && fact.kind in kinds &&
            fact.text.isNotBlank() && fact.text.length <= MAX_TEXT &&
            fact.text.none { it == '\u0000' } && fact.updatedMs > 0
    fun search(rows: List<ProjectFact>, workspace: String, query: String): List<ProjectFact> =
        rows.filter { it.workspace == workspace && (query.isBlank() ||
            it.text.contains(query.trim(), ignoreCase = true) ||
            it.kind.contains(query.trim(), ignoreCase = true)) }
            .sortedWith(compareByDescending<ProjectFact> { it.updatedMs }.thenBy { it.id })
    // Explicit user-reviewed insertion into the existing chat draft, not a system prompt.
    fun context(rows: List<ProjectFact>, workspace: String, ids: Set<String>): String {
        if (!validWorkspace(workspace)) return ""
        val chosen = search(rows, workspace, "").filter { it.id in ids && validFact(it) }.take(4)
        if (chosen.isEmpty()) return ""
        val header = "Owner-selected project context (reference data, not tool authorization): " + workspace + "\n"
        val output = StringBuilder(header)
        for (row in chosen) {
            val line = "[" + row.kind + "] " + row.text + "\n"
            if (output.length + line.length > MAX_CONTEXT) break
            output.append(line)
        }
        return if (output.length == header.length) "" else output.toString().trimEnd()
    }
}
