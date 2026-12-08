package com.nexus.os

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Separate app-private, bounded store. Failed reads/writes are not treated as an empty database. */
internal class ProjectMemoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nexus_project_memory_v1", Context.MODE_PRIVATE)
    private val key = "facts"
    private companion object { val lock=Any() }
    fun load(): List<ProjectFact> = synchronized(lock) {
        val raw = prefs.getString(key, "[]") ?: error("Memory unavailable")
        require(raw.length <= 512000) { "Memory exceeds size limit" }
        val a = JSONArray(raw)
        require(a.length() <= ProjectMemoryRules.MAX_FACTS)
        val rows = List(a.length()) { i ->
            val j = a.getJSONObject(i)
            require(j.keys().asSequence().toSet() == setOf("id","workspace","kind","text","updatedMs"))
            ProjectFact(j.getString("id"), j.getString("workspace"), j.getString("kind"), j.getString("text"), j.getLong("updatedMs"))
        }
        require(rows.all(ProjectMemoryRules::validFact) && rows.map { it.id }.distinct().size == rows.size) { "Invalid memory data" }
        rows
    }
    fun save(expected: List<ProjectFact>, next: List<ProjectFact>) = synchronized(lock) {
        check(load() == expected) { "Memory changed; reopen the screen" }
        require(next.size <= ProjectMemoryRules.MAX_FACTS && next.all(ProjectMemoryRules::validFact))
        require(next.map { it.id }.distinct().size == next.size)
        val a = JSONArray()
        next.forEach { f ->
            a.put(JSONObject().put("id",f.id).put("workspace",f.workspace).put("kind",f.kind).put("text",f.text).put("updatedMs",f.updatedMs))
        }
        val prior = prefs.getString(key,null)
        check(a.toString().length <= 512000)
        if (!prefs.edit().putString(key,a.toString()).commit()) {
            prefs.edit().putString(key,prior).commit()
            error("Memory write failed; verify before retry")
        }
    }
    fun fact(workspace:String,kind:String,text:String,existing:String?=null):ProjectFact =
        ProjectFact(existing ?: UUID.randomUUID().toString(),workspace.trim(),kind,text.trim(),System.currentTimeMillis())
}
