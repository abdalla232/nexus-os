package com.nexus.os

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

internal object RecoveryData {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val FORMAT = "nexus-data-v3"
    private const val LEGACY_FORMAT = "nexus-data-v1"
    private const val CHART_FORMAT = "nexus-data-v2"
    private fun hash(s:String)=MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun keys(j:JSONObject,vararg names:String){
        require(j.keys().asSequence().toSet()==names.toSet()){"Unexpected fields"}
    }
    private fun string(j:JSONObject,k:String,max:Int):String{
        val v=j.get(k)
        require(v is String && v.length<=max && !v.contains('\u0000')){"Invalid text field"}
        return v
    }
    private fun bool(j:JSONObject,k:String):Boolean{
        val v=j.get(k)
        require(v is Boolean){"Invalid boolean"}
        return v
    }
    private fun id(j:JSONObject,seen:MutableSet<String>){
        val v=string(j,"id",36)
        require(UUID.fromString(v).toString()==v && seen.add(v)){"Invalid or duplicate ID"}
    }
    data class Snapshot(val payload:String,val digest:String,val chats:Int,val library:Int,val tasks:Int){
        fun json()=JSONObject().put("format",FORMAT).put("payload",payload).put("sha256",digest).toString()
    }
    fun validate(payload:String):Snapshot{
        require(payload.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"Payload exceeds limit"}
        val j=JSONObject(payload)
        keys(j,"settings","tasks","sessions","library")
        val settings=j.getJSONObject("settings")
        keys(settings,"arabic","dark");bool(settings,"arabic");bool(settings,"dark")
        val tasks=j.getJSONArray("tasks")
        require(tasks.length()<=1000){"Too many tasks"}
        for(i in 0 until tasks.length()){
            val t=tasks.getJSONObject(i);keys(t,"title","done");string(t,"title",16384);bool(t,"done")
        }
        val chats=j.getJSONArray("sessions")
        require(chats.length()<=8){"Too many chats"}
        val chatIds=mutableSetOf<String>()
        for(i in 0 until chats.length()){
            val s=chats.getJSONObject(i);keys(s,"id","turns");id(s,chatIds)
            val turns=s.getJSONArray("turns");require(turns.length()<=12){"Too many turns"}
            for(n in 0 until turns.length()){
                val t=turns.getJSONObject(n)
                val fields=t.keys().asSequence().toSet()
                require(fields==setOf("user","assistant") || fields==setOf("user","assistant","tools","chart") || fields==setOf("user","assistant","tools","chart","chartOffset")){"Unexpected chat fields"}
                string(t,"user",4000);string(t,"assistant",8000)
                if(t.has("tools")){
                    val trace=t.getJSONArray("tools")
                    require(trace.length()<=8){"Too many tool entries"}
                    for(k in 0 until trace.length()){
                        val entry=trace.get(k)
                        require(entry is String && entry.length<=160 && !entry.contains('\u0000')){"Invalid tool entry"}
                    }
                    val chart=string(t,"chart",24000)
                    require(chart.isEmpty() || validatedChatChart(chart)!=null){"Invalid chat chart"}
                    if(t.has("chartOffset")){
                        val offset=t.get("chartOffset")
                        require(offset is Int && offset in 0..t.getString("assistant").length){"Invalid chart position"}
                    }
                }
            }
        }
        val library=j.getJSONArray("library")
        require(library.length()<=12){"Too many library entries"}
        val itemIds=mutableSetOf<String>()
        for(i in 0 until library.length()){
            val x=library.getJSONObject(i);keys(x,"id","name","kind","content","hash");id(x,itemIds)
            require(string(x,"name",64).isNotBlank())
            require(string(x,"kind",8) in listOf("Python","Bash","Skill"))
            val content=string(x,"content",32768)
            require(content.toByteArray(Charsets.UTF_8).size<=32768 && hash(content)==string(x,"hash",64)){"Library content hash mismatch"}
        }
        return Snapshot(payload,hash(payload),chats.length(),library.length(),tasks.length())
    }
    fun decode(raw:String):Snapshot{
        require(raw.toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"Backup exceeds limit"}
        val j=JSONObject(raw);keys(j,"format","payload","sha256")
        require(string(j,"format",32) in setOf(FORMAT,LEGACY_FORMAT,CHART_FORMAT)){"Unsupported backup format"}
        val s=validate(string(j,"payload",MAX_BYTES))
        require(s.digest==string(j,"sha256",64)){"Backup checksum mismatch"}
        return s
    }
    fun capture(context:Context):Snapshot{
        val p=context.getSharedPreferences("nexus",0)
        val c=context.getSharedPreferences("nexus_chat_v3",0)
        val l=context.getSharedPreferences("nexus_import_library_v1",0)
        val data=JSONObject()
            .put("settings",JSONObject().put("arabic",p.getBoolean("arabic",true)).put("dark",p.getBoolean("dark",false)))
            .put("tasks",JSONArray(p.getString("tasks","[]")?:"[]"))
            .put("sessions",JSONArray(c.getString("sessions","[]")?:"[]"))
            .put("library",JSONArray(l.getString("items","[]")?:"[]"))
        return validate(data.toString()).also{require(it.json().toByteArray(Charsets.UTF_8).size<=MAX_BYTES){"Backup exceeds limit"}}
    }
    // Restore a single preference file per explicit approval. No clear(), no credentials or execution.
    fun restore(context:Context,snapshot:Snapshot,section:String){
        val checked=validate(snapshot.payload)
        require(checked.digest==snapshot.digest){"Backup changed"}
        val j=JSONObject(checked.payload)
        val ok=when(section){
            "settings"->context.getSharedPreferences("nexus",0).edit()
                .putBoolean("arabic",bool(j.getJSONObject("settings"),"arabic"))
                .putBoolean("dark",bool(j.getJSONObject("settings"),"dark")).commit()
            "tasks"->context.getSharedPreferences("nexus",0).edit().putString("tasks",j.getJSONArray("tasks").toString()).commit()
            "sessions"->{
                val prefs=context.getSharedPreferences("nexus_chat_v3",0)
                check(!prefs.contains("pending_chat_turn_v1")){"Resolve the interrupted chat before restoring conversations"}
                prefs.edit().putString("sessions",j.getJSONArray("sessions").toString()).commit()
            }
            "library"->context.getSharedPreferences("nexus_import_library_v1",0).edit().putString("items",j.getJSONArray("library").toString()).commit()
            else->error("Unknown section")
        }
        check(ok){"Storage commit failed; inspect current data before retry"}
    }
}
