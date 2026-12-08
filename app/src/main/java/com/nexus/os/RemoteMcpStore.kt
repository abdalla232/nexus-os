package com.nexus.os

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal class RemoteMcpStore(context:Context){
    private val prefs=context.applicationContext.getSharedPreferences("nexus_remote_mcp_v1",Context.MODE_PRIVATE)
    private companion object{val lock=Any()}
    fun load():List<String> = synchronized(lock){
        val raw=prefs.getString("catalogs","[]")?:error("Registry unavailable")
        check(raw.length<=1500000)
        val a=JSONArray(raw)
        check(a.length()<=8)
        val rows=List(a.length()){a.getJSONObject(it).toString()}
        rows.forEach{validate(JSONObject(it))}
        check(rows.map{JSONObject(it).getJSONObject("catalog").getString("url")}.distinct().size==rows.size)
        rows
    }
    fun save(expected:List<String>,next:List<String>)=synchronized(lock){
        check(load()==expected){"Registry changed; refresh"}
        check(next.size<=8)
        val array=JSONArray()
        next.forEach{val j=JSONObject(it);validate(j);array.put(j)}
        check(next.map{JSONObject(it).getJSONObject("catalog").getString("url")}.distinct().size==next.size)
        val raw=array.toString();check(raw.length<=1500000)
        val prior=prefs.getString("catalogs",null)
        if(!prefs.edit().putString("catalogs",raw).commit()){
            prefs.edit().putString("catalogs",prior).commit()
            error("Save not confirmed")
        }
    }
    fun validate(row:JSONObject){
        val c=row.getJSONObject("catalog")
        check(c.getString("schema")=="nexus-remote-mcp-catalog-v1"&&!c.getBoolean("execution_enabled"))
        check(c.getString("url").startsWith("https://")&&c.getString("url").length<=768)
        check(c.getString("protocol") in setOf("2025-03-26","2025-06-18","2025-11-25"))
        check(c.getString("server").length<=100&&c.getLong("observed_at")>0)
        c.getBoolean("partial")
        val tools=c.getJSONArray("tools");check(tools.length()<=20)
        val names=mutableSetOf<String>()
        for(i in 0 until tools.length()){
            val t=tools.getJSONObject(i);val name=t.getString("name")
            check(Regex("[A-Za-z0-9_.-]{1,128}").matches(name)&&names.add(name))
            check(t.getString("description").length<=300)
            t.getBoolean("read_only_hint")
            if(!t.isNull("schema"))check(t.getString("schema").length<=4096)
        }
        val selection=row.getJSONArray("selected")
        check(selection.length()<=4)
        val selected=List(selection.length()){selection.getString(it)}
        check(selected.distinct().size==selected.size&&selected.all{it in names})
    }
}
