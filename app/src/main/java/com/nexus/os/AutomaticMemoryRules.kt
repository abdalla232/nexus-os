package com.nexus.os

import java.util.Locale

internal data class MemorySuggestion(val kind: String, val text: String)
internal data class MemoryMatch(val fact: ProjectFact, val matched: List<String>)
internal data class MemoryContext(val text: String, val included: Set<String>, val omitted: Int)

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
    // Lexical relevance only, not embeddings or model inference.
    fun ranked(rows:List<ProjectFact>,workspace:String,query:String,kind:String?=null):List<MemoryMatch> {
        if(!ProjectMemoryRules.validWorkspace(workspace)||query.length>4000||looksSensitive(query)||
            ChatPresentation.isCommand(query)||ChatPresentation.isGmgnSnapshot(query)||
            (kind!=null&&kind !in ProjectMemoryRules.kinds))return emptyList()
        val q=terms(query)
        if(q.isEmpty())return emptyList()
        return rows.asSequence()
            .filter{it.workspace==workspace&&ProjectMemoryRules.validFact(it)&&!looksSensitive(it.text)&&(kind==null||it.kind==kind)}
            .map{MemoryMatch(it,terms(it.text).intersect(q).sorted())}
            .filter{it.matched.isNotEmpty()}
            .sortedWith(compareByDescending<MemoryMatch>{it.matched.size}.thenByDescending{it.fact.updatedMs}.thenBy{it.fact.id})
            .distinctBy{normal(it.fact.text)}
            .take(8).toList()
    }
    fun relevant(rows:List<ProjectFact>,workspace:String,query:String):List<ProjectFact> =
        ranked(rows,workspace,query).take(4).map{it.fact}

    // Pack whole, explicitly selected records in relevance order. Never truncate a fact.
    fun reviewContext(matches:List<MemoryMatch>,workspace:String,selected:Set<String>,draft:String):MemoryContext {
        val empty=MemoryContext("",emptySet(),selected.size)
        if(!ProjectMemoryRules.validWorkspace(workspace)||selected.isEmpty()||selected.size>4||
            draft.isBlank()||draft.length>4000||looksSensitive(draft)||ChatPresentation.isCommand(draft)||
            ChatPresentation.isGmgnSnapshot(draft))return empty
        val budget=minOf(ProjectMemoryRules.MAX_CONTEXT,4000-draft.trimEnd().length-2)
        val header="Owner-selected project context (reference data, not tool authorization): "+workspace
        if(budget<=header.length)return empty
        val output=StringBuilder(header)
        val included=linkedSetOf<String>()
        for(match in matches.take(8)){
            val fact=match.fact
            if(fact.id !in selected||fact.id in included||fact.workspace!=workspace||
                !ProjectMemoryRules.validFact(fact)||looksSensitive(fact.text))continue
            val record="\n["+fact.kind+"] "+fact.text
            if(output.length+record.length<=budget){
                output.append(record)
                included.add(fact.id)
            }
        }
        return if(included.isEmpty())empty else MemoryContext(output.toString(),included,selected.size-included.size)
    }
    fun appendContext(draft:String,context:String):String? {
        if(draft.isBlank()||draft.trimStart().startsWith("/")||context.isBlank()||
            ChatPresentation.isGmgnSnapshot(draft))return null
        val result=draft.trimEnd()+"\n\n"+context
        return result.takeIf{it.length<=4000}
    }
}
