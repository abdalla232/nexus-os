package com.nexus.os

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

// Presentation only: an envelope is not a permission grant or verified provenance.
internal data class CoreField(val label: String, val value: String)
internal data class CoreSection(val title: String, val fields: List<CoreField>)
internal data class CoreView(val title: String, val sections: List<CoreSection>, val note: String)

internal object CoreResultPresentation {
    fun parse(source: String, arabic: Boolean): CoreView? {
        if (source.length !in 1..8000 || !source.trimStart().startsWith("{")) return null
        return runCatching {
            val parser = JSONTokener(source.trim())
            val root = parser.nextValue() as? JSONObject ?: return null
            if (parser.nextClean() != '\u0000' || root.opt("success") != true) return null
            val body = root.optJSONObject("data") ?: return null
            if (root.opt("route") == "LOCAL_SKILL") {
                if (body.opt("scope") != "TEXT_ONLY" || body.opt("status") != "COMPLETED") return null
                return skillResult(body, arabic)
            }
            if (root.opt("route") != "LOCAL_READ" || body.opt("source") != "NEXUS_CORE_LOCAL" ||
                body.opt("authority") != "REFERENCE_ONLY" || body.opt("observed_at") !is Number) return null
            project(body.opt("action") as? String ?: return null, body.opt("data"), arabic)
        }.getOrNull()
    }

    private fun project(action: String, data: Any?, ar: Boolean): CoreView? {
        fun t(a: String, e: String) = if (ar) a else e
        val missing = t("غير متاح", "Not available")
        fun str(obj: JSONObject, key: String) = (obj.opt(key) as? String)?.take(300) ?: missing
        fun num(obj: JSONObject, key: String, suffix: String = ""): String {
            val n = (obj.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 } ?: return missing
            return (if (n == n.toLong().toDouble()) n.toLong().toString() else String.format(Locale.US, "%.2f", n)) + suffix
        }
        fun flag(obj: JSONObject, key: String) = when (obj.opt(key)) {
            true -> t("نعم", "Yes")
            false -> t("لا", "No")
            else -> missing
        }
        fun state(value: String) = when (value) {
            "OK", "READY", "AVAILABLE" -> t("جاهز", value)
            "RUNNING" -> t("يعمل", value)
            "OPEN" -> t("مفتوح", value)
            "PAUSED" -> t("متوقف مؤقتاً", value)
            "COMPLETE", "COMPLETED" -> t("مكتمل", value)
            "LOW_MEMORY" -> t("ذاكرة منخفضة", value)
            "NOT_STARTED" -> t("لم يبدأ", value)
            "VERSION_MATCHED" -> t("الإصدار مطابق", value)
            "MISSING", "UNAVAILABLE" -> t("غير متاح", value)
            "FAILED", "TIMEOUT", "INTERRUPTED", "PARTIAL", "STOPPED" -> t(
                mapOf("FAILED" to "فشل", "TIMEOUT" to "انتهت المهلة", "INTERRUPTED" to "انقطع",
                    "PARTIAL" to "جزئي", "STOPPED" to "متوقف").getValue(value), value)
            else -> value
        }
        fun f(a: String, e: String, value: String) = CoreField(t(a, e), value)
        fun section(a: String, e: String, vararg fields: CoreField) = CoreSection(t(a, e), fields.toList())
        fun rows(array: JSONArray, make: (JSONObject) -> CoreSection): List<CoreSection> =
            (0 until minOf(array.length(), 20)).mapNotNull { array.optJSONObject(it)?.let(make) }
        fun empty(a: String, e: String) = listOf(CoreSection(t(a, e), emptyList()))
        val obj = data as? JSONObject
        val note = t("لقطة من البيانات المحلية وقت الطلب، للقراءة فقط.", "Local snapshot at request time, read-only.")
        return when (action) {
            "performance" -> {
                val groups = obj?.optJSONObject("groups") ?: return null
                if (obj.opt("scope") != "PROCESS_LOCAL_LAST_32_TURNS") return null
                val sections = listOf(
                    "LOCAL_CORE" to t("Core المحلي", "Local Core"),
                    "LOCAL_OTHER" to t("مهام محلية أخرى", "Other local"),
                    "CODEX" to "Codex"
                ).map { (key, title) ->
                    val g = groups.optJSONObject(key) ?: return null
                    CoreSection(title, listOf(
                        f("الطلبات", "Requests", num(g, "turns")),
                        f("وسيط زمن المعالجة", "Median processing", num(g, "median_ms", " ms")),
                        f("اكتمل النقل", "Transport completed", num(g, "completed_transport")),
                        f("فشل أو توقف", "Failed or stopped", num(g, "failed_or_stopped"))
                    ))
                }.toMutableList()
                obj.optJSONObject("context")?.let { c ->
                    sections.add(section("تحسين سياق المحادثة", "Context optimization",
                        f("عينات الاستعادة", "Recovery samples", num(c,"samples")),
                        f("عينات مختصرة", "Shortened samples", num(c,"excerpted_samples")),
                        f("قبل الاختصار", "Original bytes", num(c,"original_bytes"," B")),
                        f("البيانات المرسلة", "Sent bytes", num(c,"sent_bytes"," B")),
                        f("البيانات الموفرة", "Saved bytes", num(c,"saved_bytes"," B"))))
                }
                CoreView(t("أداء Nexus", "Nexus performance"),sections,t(
                    "آخر 32 طلباً في السيرفر. الوسيط لا يشمل الشبكة أو الواجهة، واكتمال النقل لا يثبت نجاح الأداة. توفير السياق بالبايت وليس التوكنات.",
                    "Last 32 server turns. Median excludes network and UI; transport completion does not prove tool success. Context savings are bytes, not tokens."))
            }
            "status" -> {
                val s = obj?.optJSONObject("supervisor") ?: return null
                val m = s.optJSONObject("memory") ?: JSONObject()
                val h = obj.optJSONObject("heartbeat") ?: JSONObject()
                CoreView(t("حالة النظام","System status"), listOf(
                    section("المحركات","Engines",
                        f("Codex","Codex",state(str(s,"codex_process"))),
                        f("Guardian جاهز","Guardian ready",flag(s,"guardian_ready")),
                        f("Guardian موقوف","Guardian paused",flag(s,"guardian_paused")),
                        f("مدة التشغيل","Uptime",num(s,"uptime_s"," s"))),
                    section("الموارد","Resources",
                        f("الذاكرة المتاحة","Available RAM",num(m,"available_bytes"," B")),
                        f("الذاكرة الكلية","Total RAM",num(m,"total_bytes"," B")),
                        f("حالة الموارد","Admission",state(str(s,"admission")))),
                    section("المهام","Jobs",
                        f("نشطة","Active",num(s,"active_jobs")),
                        f("فاشلة","Failed",num(s,"failed_jobs")),
                        f("منقطعة","Interrupted",num(s,"interrupted_jobs")),
                        f("خطأ السجل","Ledger error",flag(s,"ledger_error"))),
                    section("نبض النظام","Heartbeat",
                        f("مفعّل","Enabled",flag(h,"enabled")),
                        f("عمر العينة","Sample age",num(h,"age_seconds"," s")),
                        f("قديمة","Stale",flag(h,"stale")),
                        f("خطأ التخزين","Storage error",flag(h,"storage_error")),
                        f("الأهداف مفعّلة","Goals enabled",flag(obj,"goals_enabled")),
                        f("المهارات مفعّلة","Runtime enabled",flag(obj,"runtime_enabled")))
                ),note)
            }
            "goals" -> {
                val a = data as? JSONArray ?: return null
                CoreView(t("الأهداف","Goals"),rows(a) { g -> CoreSection(str(g,"title"),listOf(
                    f("الحالة","State",state(str(g,"state"))),
                    f("التقدم","Progress",num(g,"done")+" / "+num(g,"total")),
                    f("الخطوة التالية","Next step",str(g,"next"))
                )) }.ifEmpty { empty("لا أهداف مسجلة","No recorded goals") },note)
            }
            "skills","runtime" -> {
                if (obj == null) return null
                val a = obj.optJSONArray("skills")
                if (action=="skills" && a==null) return null
                val title = if(action=="skills") t("مهارات المشروع","Project skills") else t("المهارات النصية المثبتة","Installed text skills")
                val sections = if (action=="runtime" && obj.opt("enabled")==false)
                    empty("محرك المهارات غير مفعّل","Runtime disabled")
                else rows(a ?: return null) { s ->
                    val fields=mutableListOf(f("الوصف","Description",str(s,"description")))
                    if(action=="skills") fields.add(f("الحالة","Status",state(str(s,"status"))))
                    else {
                        val steps=s.optJSONArray("steps")
                        fields.add(f("العمليات","Operations",if(steps==null)missing else (0 until minOf(steps.length(),10)).mapNotNull{steps.opt(it) as? String}.joinToString(", ").take(300)))
                    }
                    CoreSection(str(s,"id"),fields)
                }.ifEmpty { empty("لا مهارات مسجلة","No recorded skills") }
                CoreView(title,sections,note)
            }
            "workflows" -> {
                val a=obj?.optJSONArray("jobs") ?: return null
                val sections=mutableListOf(section("السجل","Ledger",f("خطأ السجل","Ledger error",flag(obj,"ledger_error"))))
                sections.addAll(rows(a){ j ->
                    val fields=mutableListOf(f("الحالة","Status",state(str(j,"status"))),f("المدة","Elapsed",num(j,"elapsed_ms"," ms")))
                    if(j.has("workflow_state")) fields.add(f("نتيجة الخطة","Workflow result",state(str(j,"workflow_state"))))
                    j.optJSONArray("steps")?.let { steps -> for(i in 0 until minOf(steps.length(),3)) steps.optJSONObject(i)?.let { step ->
                        fields.add(CoreField(str(step,"tool"),state(str(step,"status"))))
                    } }
                    CoreSection(str(j,"script"),fields)
                }.ifEmpty { empty("لا نتائج مسجلة","No recorded receipts") })
                CoreView(t("نتائج التنفيذ","Workflow receipts"),sections,note)
            }
            "mcp" -> {
                val a=obj?.optJSONArray("providers") ?: return null
                CoreView(t("حالة MCP","MCP status"),rows(a){ p ->
                    val fields=mutableListOf(
                        f("الإصدار المثبت في المشروع","Pinned version",str(p,"version_pin")),
                        f("حالة المكتبة","Runtime",state(str(p,"runtime"))),
                        f("قراءة X","X read permission",flag(p,"chat_x_read")),
                        f("اتصال دائم","Persistent connection",flag(p,"persistent_connection")))
                    p.optJSONArray("actions")?.let { actions ->
                        for(i in 0 until minOf(actions.length(),8)) actions.optJSONObject(i)?.let { act ->
                            fields.add(CoreField(str(act,"id"),flag(act,"allowed")+" · "+(act.optJSONObject("last_job")?.let{state(str(it,"status"))} ?: missing)))
                        }
                    }
                    CoreSection(str(p,"id"),fields)
                }.ifEmpty { empty("لا مزودين مسجلين","No recorded providers") },
                    t("حالة المكتبة والصلاحيات ليست اختبار اتصال حياً.","Runtime and permission state are not a live connectivity test."))
            }
            "events" -> {
                if(obj==null) return null
                val a=obj.optJSONArray("events")
                val fields=mutableListOf(f("النبض مفعّل","Heartbeat enabled",flag(obj,"enabled")),
                    f("قديمة","Stale",flag(obj,"stale")),f("خطأ التخزين","Storage error",flag(obj,"storage_error")))
                if(a!=null)fields.add(f("الأحداث المسجلة","Recorded events",a.length().toString()))
                val sections=mutableListOf(CoreSection(t("الحالة","State"),fields))
                if(a!=null) sections.addAll(rows(a) { event ->
                    val code=str(event,"event")
                    val title=when(code){
                        "STARTED"->t("بدأ النبض","Heartbeat started")
                        "STOPPED"->t("توقف النبض","Heartbeat stopped")
                        "PREVIOUS_STOP_UNKNOWN"->t("سبب التوقف السابق غير معروف","Previous stop unknown")
                        "SAMPLE_FAILED"->t("فشلت العينة","Sample failed")
                        "SAMPLE_RECOVERED"->t("تعافت القراءة","Sample recovered")
                        "STATE_CHANGED"->t("تغيرت حالة محرك","Service state changed")
                        "TICK_GAP"->t("فجوة بين العينات","Sampling gap")
                        else->code
                    }
                    val details=mutableListOf<CoreField>()
                    val at=(event.opt("at") as? Number)?.toLong()
                    if(at!=null && at in 1..253402300799L) details.add(f("الوقت","Time",
                        java.text.DateFormat.getDateTimeInstance().format(java.util.Date(at*1000))))
                    if(code=="STATE_CHANGED"){
                        details.add(f("المحرك","Service",str(event,"service")))
                        details.add(f("من","Before",state(str(event,"before"))))
                        details.add(f("إلى","After",state(str(event,"after"))))
                    }
                    CoreSection(title,details)
                }.ifEmpty { empty("لا أحداث مسجلة","No recorded events") })
                CoreView(t("أحداث النظام","System events"),sections,
                    t("تفاصيل الجدولة الإضافية متاحة في البيانات الخام.","Additional scheduler details are available in raw data."))
            }
            else -> null
        }
    }

    private fun skillResult(body: JSONObject, ar: Boolean): CoreView? {
        val results=body.optJSONObject("results") ?: return null
        val id=body.opt("id") as? String ?: return null
        val fields=mutableListOf<CoreField>()
        for(key in listOf("line_count","word_count","sha256","json_validate","json_keys")){
            if(!results.has(key))continue
            val value=results.opt(key)
            fields.add(CoreField(key,value?.toString()?.take(300) ?: "—"))
        }
        if(fields.isEmpty())return null
        return CoreView(if(ar)"نتيجة مهارة نصية" else "Text skill result",
            listOf(CoreSection(id.take(80),fields)),
            if(ar)"نتيجة مسجلة، لا تعني تنفيذ أي مهام إضافية." else "Recorded result; no additional task execution implied.")
    }
}
