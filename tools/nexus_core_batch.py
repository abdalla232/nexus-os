"""Coordinate bounded local evidence reads within one existing Codex turn."""
import json
from nexus_core_read import TOOL_NAME, TOOL, MAX_CALLS, envelope

BATCH_NAME = "nexus_core_batch"
ACTIONS = ("status","events","goals","skills","runtime","mcp","workflows","performance")
BATCH_TOOL = {"name":BATCH_NAME,
              "description":"Read two or three distinct local Core sources in one call. Shares the five-read per-turn budget with nexus_core_read. No execution or mutation. Results have individual success indicators.",
              "inputSchema":{"type":"object","properties":{"actions":{"type":"array","items":{"type":"string","enum":list(ACTIONS)},"minItems":2,"maxItems":3}},"required":["actions"],"additionalProperties":False}}

class Coordinator:
    def __init__(self, reader):
        self.reader = reader
        self.requests = 0

    def dispatch(self, name, args, deadline):
        self.requests += 1
        if self.requests > MAX_CALLS:
            return envelope(False,{"error":"CORE_CALL_LIMIT"})
        if not self.reader.permitted(deadline):
            return envelope(False,{"error":"CORE_DENIED"})
        if name == TOOL_NAME:
            return self.reader.dispatch(name,args,deadline)
        if name != BATCH_NAME or not isinstance(args,dict) or set(args)!={"actions"}:
            return envelope(False,{"error":"CORE_BATCH_INVALID"})
        actions = args["actions"]
        if (not isinstance(actions,list) or not 2<=len(actions)<=3
                or any(not isinstance(a,str) or a not in ACTIONS for a in actions)
                or len(set(actions))!=len(actions)):
            return envelope(False,{"error":"CORE_BATCH_INVALID"})
        if self.reader.calls+len(actions)>MAX_CALLS:
            return envelope(False,{"error":"CORE_CALL_LIMIT"})
        results = []
        for action in actions:
            if not self.reader.permitted(deadline):
                return envelope(False,{"error":"CORE_DENIED"})
            result = self.reader.dispatch(TOOL_NAME,{"action":action},deadline)
            results.append({"action":action,"success":result["success"],
                            "data":json.loads(result["contentItems"][0]["text"])})
        if not self.reader.permitted(deadline):
            return envelope(False,{"error":"CORE_DENIED"})
        return envelope(True,{"source":"NEXUS_CORE_BATCH","all_succeeded":all(r["success"] for r in results),
                              "results":results,"authority":"REFERENCE_ONLY"})
