"""Exact owner-selected local workflow drafts, not an execution engine."""
import re
from nexus_capabilities import CATALOG
from nexus_plan import PLAN_MARKER, valid_steps
from nexus_core_workflow import TOOLS

PREFIX = "/workflow"
COMMAND = re.compile(r"/workflow ([a-z_]+(?:,[a-z_]+){1,2})\Z")

def answer(prompt, offered):
    if not isinstance(prompt,str) or not (prompt==PREFIX or prompt.startswith(PREFIX+" ") or prompt.startswith(PREFIX+"\n") or prompt.startswith(PREFIX+"\t")):
        return None
    match = COMMAND.fullmatch(prompt)
    steps = tuple(match.group(1).split(",")) if match else ()
    if not valid_steps(steps) or not set(steps)<=TOOLS:
        return "خطة غير صالحة: اختر مهمتين أو ثلاثاً مختلفتين من منشئ الخطط. لم تُنفذ أي مهمة."
    if offered is None or not set(steps)<=offered:
        return "Guardian: WORKFLOW_PERMISSION_DENIED. لم تُنفذ أي مهمة."
    lines = ["خطة محلية مرتبة، لم تُنفذ بعد:"]
    for i,step in enumerate(steps,1):
        row=CATALOG[step]
        lines.append(f"{i}. {row['ar']} — {row['description']}")
    lines.append("الحد المعلن لمهل الخطوات: "+str(sum(CATALOG[s]["timeout_seconds"] for s in steps))+" ثانية. تتوقف الخطة عند فشل خطوة أو نتيجة جزئية. وافق على الخطة المحددة لتشغيلها.")
    lines.append(PLAN_MARKER+" "+",".join(steps))
    return "\n".join(lines)
