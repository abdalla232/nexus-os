package com.nexus.os

import java.util.Locale

internal data class MemorySuggestion(val kind: String, val text: String)

/** Deterministic local assistance; never saves or sends on its own. */
internal object AutomaticMemoryRules {
    private val explicit = Regex("^(?:remember(?: that)?|save this|تذكر|تذكّر|احفظ|سجل|سجّل)\\s*[:：،]?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val secret = Regex("(?i)(api[ _-]?key|private[ _-]?key|seed[ _-]?phrase|password|bearer\\s+|access[ _-]?token|secret[ _-]?key|مفتاح\\s*(خاص|سري)|كلمة\\s*(المرور|السر)|رمز\\s*الربط|-----BEGIN)")
    private val longToken = Regex("[A-Za-z0-9_+/=-]{40,}")
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val ignored = setOf("the","and","for","this","that","with","from","what","how","please","about","into","هذه","هذا","على","الى","من","في","كيف","شو","عن","عند","مع","بدي","اللي","انا","بدنا","ممكن")
    private fun normal(text:String):String = text.lowercase(Locale.ROOT)
        .replace(Regex("[\\u064B-\\u065F\\u0640]"), "")
        .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ي')
        .trim().replace(Regex("\\s+")," ")
    private fun terms(text:String):Set<String> = words.findAll(normal(text)).map{it.value}
        .filter{it.length>=3&&it !in ignored}.take(96).toSet()
    fun looksSensitive(text:String):Boolean = secret.containsMatchIn(text)||longToken.containsMatchIn(text)
    fun suggest(message:String):MemorySuggestion? {
        val raw=message.trim()
        if(raw.length !in 1..700 || raw.contains('\n') || raw.contains('\r') || looksSensitive(raw))return null
        val match=explicit.matchEntire(raw)?:return null
        val value=match.groupValues[1].trim()
        if(value.length !in 5..ProjectMemoryRules.MAX_TEXT || looksSensitive(value))return null
        return MemorySuggestion("FACT",value)
    }
    fun duplicate(rows:List<ProjectFact>,workspace:String,text:String,excluding:String?=null):Boolean =
        rows.any{it.workspace==workspace&&it.id!=excluding&&normal(it.text)==normal(text)}
    fun relevant(rows:List<ProjectFact>,workspace:String,query:String):List<ProjectFact> {
        if(!ProjectMemoryRules.validWorkspace(workspace)||query.length>4000||looksSensitive(query))return emptyList()
        val q=terms(query)
        if(q.isEmpty())return emptyList()
        return rows.asSequence().filter{it.workspace==workspace&&ProjectMemoryRules.validFact(it)&&!looksSensitive(it.text)}
            .map{it to terms(it.text).intersect(q).size}
            .filter{it.second>0}
            .sortedWith(compareByDescending<Pair<ProjectFact,Int>>{it.second}.thenByDescending{it.first.updatedMs}.thenBy{it.first.id})
            .take(4).map{it.first}.toList()
    }
    fun appendContext(draft:String,context:String):String? {
        if(draft.isBlank()||draft.trimStart().startsWith("/")||context.isBlank()||
            ChatPresentation.isGmgnSnapshot(draft))return null
        val result=draft.trimEnd()+"\n\n"+context
        return result.takeIf{it.length<=4000}
    }
}
