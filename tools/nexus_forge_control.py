"""Approved, local candidate preparation only; no model or build execution."""
import shutil
import uuid
import unicodedata
from pathlib import Path
from nexus_forge import ROOT, BASE, prepare, validate_title
from nexus_supervisor import admission, memory

SCOPES={"docs","chat-ui"}

def validate(data):
    if not isinstance(data,dict) or set(data) not in ({"request","task","scope","approved"},{"request","task","scope","approved","title"}) or data["approved"] is not True:
        raise ValueError("Explicit approval required")
    req,task,scope=data["request"],data["task"],data["scope"]
    if not isinstance(req,str) or len(req)!=36 or str(uuid.UUID(req))!=req:
        raise ValueError("Invalid request ID")
    if not isinstance(scope,str) or scope not in SCOPES:
        raise ValueError("Invalid scope")
    if not isinstance(task,str) or not 0<len(task.strip())<=500 or len(task)>500:
        raise ValueError("Invalid task length")
    if any(unicodedata.category(c).startswith("C") and c not in ("\n","\t") for c in task):
        raise ValueError("Invalid control characters")
    if "title" in data:validate_title(data["title"])
    return req,task.strip(),scope

class ForgeControl:
    def __init__(self,lock,guardian,root=ROOT,base=BASE,prepare_fn=prepare,resource_ok=None):
        self.lock=lock;self.guardian=guardian;self.root=Path(root);self.base=Path(base)
        self.prepare_fn=prepare_fn;self.resource_ok=resource_ok or self.resources
        self.requests={}
    def resources(self):
        return admission(memory())=="OK" and shutil.disk_usage(self.root).free>=1024**3
    def create(self,data):
        req,task,scope=validate(data)
        if not self.lock.acquire(False):
            return 409,{"error":"busy; refresh before retry"}
        try:
            if req in self.requests:
                return 409,{"error":"request already used; refresh dashboard"}
            if len(self.requests)>=64:
                return 409,{"error":"session creation limit; restart bridge"}
            if not self.resource_ok():
                return 409,{"error":"resources unavailable"}
            # Approval is checked against the current persisted Guardian state.
            if not self.guardian.authorize_forge_prepare():
                return 409,{"error":"guardian paused or unavailable"}
            self.requests[req]=True
            try:
                result,_=self.prepare_fn(task,scope,self.root,self.base,**({"title":validate_title(data["title"])} if "title" in data else {}))
                self.guardian.record_forge_prepare(True,result["id"])
                return 200,{"id":result["id"],"scope":result["scope"],"status":"PREPARED"}
            except Exception:
                try:self.guardian.record_forge_prepare(False)
                except (OSError,ValueError):pass
                return 503,{"error":"prepare outcome uncertain; refresh dashboard, do not retry automatically"}
        finally:
            self.lock.release()
