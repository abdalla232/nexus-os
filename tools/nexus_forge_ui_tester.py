"""Approved, fixed Kotlin JVM test from Forge UI. No arbitrary code or build scripts."""
import re
import time
from pathlib import Path
from nexus_forge import BASE, save
from nexus_forge_tester import verified_candidate, run_contract, EXPECTED
from nexus_supervisor import admission, memory, MIB

DIGEST=re.compile(r"[0-9a-f]{64}")
COMPILER=re.compile(r"kotlin-compiler-embeddable-[0-9A-Za-z.\-]+\.jar")
STATUSES={"KOTLIN_TESTED","COMPILE_FAILED","CONTRACT_FAILED"}

def resources():
    sample=memory()
    return admission(sample)=="OK" and (sample.get("available_bytes") or 0)>=1024*MIB

def preview(cid,base=BASE):
    data,_,digest=verified_candidate(cid,base)
    return {"id":cid,"source_sha256":digest,"base":data["base"],"cases":23,
            "target":"ChatPresentation.kt","mode":"FIXED_JVM_CONTRACT"}

class Tester:
    def __init__(self,lock,guardian,base=BASE,runner=run_contract,resource_ok=resources):
        self.lock=lock;self.guardian=guardian;self.base=Path(base)
        self.runner=runner;self.resource_ok=resource_ok
    def run(self,request):
        if not isinstance(request,dict) or set(request)!={"id","source_sha256","approved"} or request["approved"] is not True:
            raise ValueError("Explicit approval required")
        cid=request["id"];digest=request["source_sha256"]
        if not isinstance(digest,str) or not DIGEST.fullmatch(digest):raise ValueError("Invalid source digest")
        if not self.lock.acquire(False):return 409,{"error":"busy"}
        try:
            data,source,actual=verified_candidate(cid,self.base)
            if actual!=digest:return 409,{"error":"source changed; preview again"}
            if not self.resource_ok():return 409,{"error":"need at least 1024 MiB available RAM"}
            if not self.guardian.authorize_forge_test():return 409,{"error":"guardian paused or unavailable"}
            started=time.monotonic()
            status,log,compiler=self.runner(source)
            if status not in STATUSES or not isinstance(log,str) or not isinstance(compiler,str) or not COMPILER.fullmatch(compiler):
                raise ValueError("Invalid test evidence")
            if status=="KOTLIN_TESTED" and log.strip()!=EXPECTED:
                raise ValueError("Invalid success evidence")
            checked,_,after=verified_candidate(cid,self.base)
            if after!=digest or checked["base"]!=data["base"]:raise ValueError("Candidate changed during testing")
            elapsed=int((time.monotonic()-started)*1000)
            with self.guardian.lock:
                if self.guardian.paused or self.guardian.failed or self.guardian.path is None:
                    return 409,{"error":"guardian paused; result not recorded"}
                checked.update(test_status=status,test_source_sha256=digest,tested_at=int(time.time()),
                    test_duration_ms=elapsed,test_compiler=compiler,test_log=log[-4000:])
                save(self.base/cid,checked)
                self.guardian._event("FORGE_TEST_"+status,"forge_test","owner",cid)
            # Do not expose arbitrary compiler output or paths to the bridge.
            return 200,{"id":cid,"status":status,"source_sha256":digest,
                "duration_ms":elapsed,"compiler":compiler,"cases":23,
                "passed":23 if status=="KOTLIN_TESTED" else None,
                "full_android_build":False}
        except (ValueError,OSError,RuntimeError,TypeError,KeyError):
            return 503,{"error":"test stopped; refresh candidate before retry"}
        finally:self.lock.release()
