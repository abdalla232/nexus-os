"""Strict first-slice reviewer: only a reviewed, bounded presentation change.
Does not execute model-generated source or certify Kotlin runtime behavior.
"""
from nexus_agent import parse_proposal

BASELINE = "package com.nexus.os\n\n// Presentation only. Never use these functions to authorize or dispatch an action.\ninternal object ChatPresentation {\n    private val action = Regex(\"NEXUS_ACTION: (python_check|tools_check|workspace_check)\")\n    private const val marker = \"NEXUS_ACTION:\"\n    fun isCommand(value: String): Boolean = value.trimStart().startsWith(\"/\")\n    fun displayAnswer(raw: String, streaming: Boolean = false): String {\n        val tail = raw.trimEnd()\n        val last = tail.substringAfterLast('\\n').trimEnd('\\r')\n        val exact = action.matches(last)\n        // Withhold a partial protocol line while receiving text; don't change history.\n        val partial = streaming && last.isNotEmpty() &&\n            (marker.startsWith(last) || (last.startsWith(marker) &&\n                listOf(\"python_check\",\"tools_check\",\"workspace_check\").any {\n                    (marker + \" \" + it).startsWith(last)\n                }))\n        return if (exact || partial) tail.substringBeforeLast('\\n', \"\").trimEnd() else raw\n    }\n}\n"
EXACT_OLD = "val exact = action.matches(last)"
EXACT_NEW = "val exact = action.matches(last) && tail.indexOf(marker) == tail.lastIndexOf(marker)"
PARTIAL_OLD = "val partial = streaming && last.isNotEmpty() &&"
PARTIAL_NEW = "val partial = streaming && last.isNotEmpty() &&\n            tail.substringBeforeLast('\\n', \"\").indexOf(marker) < 0 &&"

def reference_source():
    return BASELINE.replace(EXACT_OLD,EXACT_NEW).replace(PARTIAL_OLD,PARTIAL_NEW)

def review(old,new):
    if old!=BASELINE:
        return False,"BASELINE_NOT_REVIEWED"
    if new!=reference_source():
        return False,"UNREVIEWED_SOURCE_CHANGE"
    return True,"STATIC_CONTRACT_MATCH"

def contract_prompt():
    return ("This first experiment has a strict reviewed edit contract. "
            "Keep every other byte of the source unchanged, including final newline. "
            "Make exactly these two substitutions: "
            + repr(EXACT_OLD)+" -> "+repr(EXACT_NEW)+"; "
            + repr(PARTIAL_OLD)+" -> "+repr(PARTIAL_NEW)+". "
            "The backend accepts only one marker and a single ASCII space after the colon; "
            "never broaden marker syntax. The second change prevents hiding partial "
            "markers after earlier marker occurrences. Output the JSON replacement as instructed. ")

def backend_cases():
    # Actual backend parser, not an execution of generated Kotlin.
    cases=[
        ("answer\nNEXUS_ACTION: python_check","python_check"),
        ("answer\nNEXUS_ACTION: tools_check \t\n","tools_check"),
        ("answer\r\nNEXUS_ACTION: workspace_check","workspace_check"),
        ("answer\n NEXUS_ACTION: python_check",None),
        ("answer\nNEXUS_ACTION:  python_check",None),
        ("answer\nNEXUS_ACTION:python_check",None),
        ("answer\nNEXUS_ACTION:\tpython_check",None),
        ("answer\nNEXUS_ACTION: unknown",None),
        ("NEXUS_ACTION: example\nNEXUS_ACTION: tools_check",None),
        ("NEXUS_ACTION: tools_check\nanswer",None),
    ]
    return [(text,expected,parse_proposal(text)) for text,expected in cases]

def verify_backend():
    rows=backend_cases()
    return all(expected==actual for _,expected,actual in rows),len(rows)
