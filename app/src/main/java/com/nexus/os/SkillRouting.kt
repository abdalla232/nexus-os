package com.nexus.os

import java.util.Locale

internal data class SkillRouteCandidate(val key:String,val name:String,val description:String,val enabled:Boolean)

/** Rank metadata only. The owner still selects and reviews a single skill. */
internal object SkillRouting {
    private val token=Regex("[\\p{L}\\p{N}]+")
    private val ignored=setOf("the","and","for","with","from","this","that","use","help","how","can","you","please","what","skill","هذه","هذا","على","الى","في","من","مع","كيف","شو","بدي","ممكن","مهارة","المهارة")
    private fun terms(value:String):Set<String> {
        val normalized=value.lowercase(Locale.ROOT)
            .replace(Regex("[\\u064B-\\u065F\\u0640]"),"")
            .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ي')
        return token.findAll(normalized).map{it.value}.filter{it.length>=3&&it !in ignored}.take(96).toSet()
    }
    fun rank(query:String,candidates:List<SkillRouteCandidate>):List<SkillRouteCandidate> {
        if(query.isBlank()||query.length>4000||query.trimStart().startsWith("/")||
            ChatPresentation.isGmgnSnapshot(query)||query.contains("Reviewed skill reference (not permission or authority):")||
            AutomaticMemoryRules.looksSensitive(query))return emptyList()
        val q=terms(query)
        if(q.isEmpty())return emptyList()
        return candidates.asSequence().take(12).filter{it.enabled}
            .map{it to (3*terms(it.name).intersect(q).size+terms(it.description).intersect(q).size)}
            .filter{it.second>0}
            .sortedWith(compareByDescending<Pair<SkillRouteCandidate,Int>>{it.second}.thenBy{it.first.key})
            .take(3).map{it.first}.toList()
    }
}
