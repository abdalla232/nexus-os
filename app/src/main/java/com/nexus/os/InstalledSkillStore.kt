package com.nexus.os

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal object SkillInstallRules {
    private const val component="[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}"
    private const val pathComponent="(?:[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}|\\.[A-Za-z0-9_][A-Za-z0-9_.-]{0,98})"
    private val sourcePattern=Regex("https://github\\.com/($component)/($component)/blob/([0-9a-f]{40})/((?:$pathComponent/){0,12}SKILL\\.md)")
    private val command=Regex("^(?:/skill install|install skill|ثبت المهارة|ثبّت المهارة|نزل المهارة|نزّل المهارة|ضيف المهارة)\\s+(https://\\S+)$",RegexOption.IGNORE_CASE)
    private val repositoryPattern=Regex("https://github\\.com/($component)/($component)/?")
    fun isRepository(url:String):Boolean=url.length<=256&&repositoryPattern.matches(url)&&!url.trimEnd('/').endsWith(".git",ignoreCase=true)
    fun requestedUrl(text:String):String?=command.matchEntire(text.trim())?.groupValues?.get(1)?.takeIf{it.length<=1024}
    fun sourceKey(url:String):String? {
        if(url.length>1024)return null
        val match=sourcePattern.matchEntire(url)?:return null
        return match.groupValues[1]+"/"+match.groupValues[2]+"/"+match.groupValues[4]
    }
    fun hash(text:String):String=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
}
internal data class InstalledSkill(val source:String,val name:String,val description:String,val content:String,val sha256:String,val enabled:Boolean){
    val key get()=SkillInstallRules.sourceKey(source)?:error("Invalid skill source")
    fun valid():Boolean =
        SkillInstallRules.sourceKey(source)!=null&&Regex("[a-z0-9][a-z0-9-]{0,63}").matches(name)&&
            description.isNotBlank()&&description.length<=300&&content.isNotBlank()&&
            content.toByteArray(Charsets.UTF_8).size<=65536&&
            content.none{it.code<32&&it!='\r'&&it!='\n'&&it!='\t'}&&SkillInstallRules.hash(content)==sha256
    fun json()=JSONObject().put("source",source).put("name",name).put("description",description)
        .put("content",content).put("sha256",sha256).put("enabled",enabled)
    companion object{
        fun fromJson(j:JSONObject,preview:Boolean=false):InstalledSkill {
            val result=InstalledSkill(j.getString("source"),j.getString("name"),j.getString("description"),
                j.getString("content"),j.getString("sha256"),if(preview)true else j.getBoolean("enabled"))
            check(result.valid()){"Invalid skill content"}
            if(preview)check(j.getString("mode")=="INSTRUCTIONS_ONLY"&&j.getInt("bytes")==result.content.toByteArray(Charsets.UTF_8).size)
            return result
        }
    }
}

/** App-local reviewed instructions, not a Codex CLI installation or executable skill. */
internal class InstalledSkillStore(context:Context){
    private val prefs=context.applicationContext.getSharedPreferences("nexus_installed_skills_v1",Context.MODE_PRIVATE)
    private companion object{val lock=Any();const val LIMIT=12;const val MAX_JSON=5*1024*1024}
    fun load():List<InstalledSkill> = synchronized(lock){
        val raw=prefs.getString("items","[]")?:error("Registry missing")
        check(raw.length<=MAX_JSON)
        val a=JSONArray(raw)
        check(a.length()<=LIMIT)
        val rows=List(a.length()){InstalledSkill.fromJson(a.getJSONObject(it))}
        check(rows.map{it.key}.distinct().size==rows.size)
        rows
    }
    fun save(expected:List<InstalledSkill>,next:List<InstalledSkill>) = synchronized(lock){
        check(load()==expected){"Registry changed; refresh"}
        check(next.size<=LIMIT&&next.all{it.valid()}&&next.map{it.key}.distinct().size==next.size)
        val a=JSONArray();next.forEach{a.put(it.json())}
        val raw=a.toString();check(raw.length<=MAX_JSON)
        val previous=prefs.getString("items",null)
        if(!prefs.edit().putString("items",raw).commit()){
            prefs.edit().putString("items",previous).commit()
            error("Registry save not confirmed")
        }
    }
}
