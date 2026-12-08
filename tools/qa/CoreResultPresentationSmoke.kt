package com.nexus.os

// Standalone JVM smoke fixture; requires a real org.json implementation on classpath.
private fun envelope(action:String,data:String):String =
    """{"success":true,"route":"LOCAL_READ","data":{"source":"NEXUS_CORE_LOCAL","authority":"REFERENCE_ONLY","action":"$action","observed_at":1,"data":$data}}"""

fun main(){
    val performance=envelope("performance","""{"scope":"PROCESS_LOCAL_LAST_32_TURNS","groups":{"LOCAL_CORE":{"turns":2,"completed_transport":2,"failed_or_stopped":0,"median_ms":5.5},"LOCAL_OTHER":{"turns":0,"completed_transport":0,"failed_or_stopped":0,"median_ms":null},"CODEX":{"turns":1,"completed_transport":1,"failed_or_stopped":0,"median_ms":1250}},"context":{"samples":1,"excerpted_samples":1,"original_bytes":10000,"sent_bytes":8000,"saved_bytes":2000}}""")
    val en=checkNotNull(CoreResultPresentation.parse(performance,false))
    check(en.sections.size==4)
    check(en.sections[0].fields.any{it.value=="5.50 ms"})
    check(en.sections[1].fields.any{it.label=="Median processing"&&it.value=="Not available"})
    check(en.sections.last().fields.any{it.label=="Saved bytes"&&it.value=="2000 B"})
    check(CoreResultPresentation.parse(performance,true)?.title=="أداء Nexus")
    check(CoreResultPresentation.parse(performance.replace("\"success\":true","\"success\":false"),false)==null)
    check(CoreResultPresentation.parse(performance+" extra",false)==null)
    check(CoreResultPresentation.parse(performance.replace("REFERENCE_ONLY","EXECUTE"),false)==null)
    check(CoreResultPresentation.parse("""{"arbitrary":1}""",false)==null)
    val goals=checkNotNull(CoreResultPresentation.parse(envelope("goals","[]"),false))
    check(goals.sections.single().title=="No recorded goals")
    val plan=checkNotNull(CoreResultPresentation.parse(envelope("workflows","""{"ledger_error":false,"jobs":[{"script":"multi_step_plan","status":"COMPLETED","workflow_state":"PARTIAL","steps":[{"tool":"python_check","status":"FAILED"}]}]}"""),false))
    check(plan.sections.last().fields.any{it.label=="Workflow result"&&it.value=="PARTIAL"})
    val runtime=checkNotNull(CoreResultPresentation.parse(envelope("runtime","""{"enabled":false}"""),false))
    check(runtime.sections.single().title=="Runtime disabled")
    val skill=checkNotNull(CoreResultPresentation.parse("""{"success":true,"route":"LOCAL_SKILL","data":{"id":"count","scope":"TEXT_ONLY","status":"COMPLETED","results":{"word_count":3}}}""",false))
    check(skill.sections.single().fields.single().value=="3")
    check(CoreResultPresentation.parse(envelope("unknown","{}"),false)==null)
    println("CORE_RESULT_PRESENTATION_PASS")
}
