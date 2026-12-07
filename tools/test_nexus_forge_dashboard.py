import json
import tempfile
import unittest
from pathlib import Path
from nexus_forge_dashboard import dashboard

CID="a"*12
RID=CID+"-"+"b"*8
SID=RID+"-"+"c"*8
D="d"*64

class DashboardTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
    def put(self,group,name,data):
        p=self.root/group/name;p.mkdir(parents=True,exist_ok=True)
        (p/"manifest.json").write_text(json.dumps(data))
    def test_empty(self):
        self.assertEqual(dashboard(self.root)["candidates"],[])
    def test_metadata_only(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"chat-ui","base":"a"*40,
            "status":"REVIEW_REQUIRED","source_sha256":D,"test_source_sha256":D,
            "test_status":"KOTLIN_TESTED","test_log":"KOTLIN_CONTRACT_PASS 23",
            "title":"Recovery notes","task":"private task","token":"secret","test_duration_ms":15457})
        self.put("release-candidates",RID,{"candidate":CID,"status":"APK_BUILT_SIGNATURE_VERIFIED",
            "package":"com.nexus.os.preview","apk_sha256":D,"signer_sha256":D,"source_sha256":D})
        self.put("recovery-snapshots",SID,{"release":RID,"status":"APK_SNAPSHOT_VERIFIED",
            "signer_match":True,"previous_sha256":D,"candidate_sha256":D,"signer_sha256":D})
        result=dashboard(self.root)
        self.assertEqual(result["candidates"][0]["test"],"KOTLIN_TESTED")
        self.assertEqual(result["releases"][0]["status"],"APK_BUILT_SIGNATURE_VERIFIED")
        self.assertTrue(result["snapshots"][0]["signer_match"])
        self.assertEqual(result["candidates"][0]["title"],"Recovery notes")
        self.assertNotIn("secret",str(result));self.assertNotIn("private task",str(result))
        self.assertFalse(result["live_validation"])
    def test_projects_only_recorded_scoped_file(self):
        path = "app/src/main/java/com/nexus/os/ChatPresentation.kt"
        data = {"id": CID, "base": "a" * 40, "scope": "chat-ui", "status": "REVIEW_REQUIRED", "changed": [path]}
        self.put("forge-workspaces", CID, data)
        self.assertEqual(dashboard(self.root)["candidates"][0]["changed_files"], [path])
        self.put("forge-workspaces", CID, {**data, "changed": [".env", path]})
        self.assertEqual(dashboard(self.root)["candidates"][0]["changed_files"], [])

    def test_legacy_title(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"docs","base":"a"*40,
            "task":"تحسين المحادثة\\u202e".replace("\\u202e","\u202e")+"\n"+"private second line"})
        title=dashboard(self.root)["candidates"][0]["title"]
        self.assertEqual(title,"تحسين المحادثة")
    def test_title_bound(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"docs","base":"a"*40,"task":"x"*150})
        self.assertEqual(len(dashboard(self.root)["candidates"][0]["title"]),80)
    def test_document_progress(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"docs","base":"a"*40,"status":"NO_CHANGES","plan_status":"PLAN_READY"})
        row=dashboard(self.root)["candidates"][0]
        self.assertEqual(row["progress"]["steps"],[True,True,False])
        self.assertEqual(row["progress"]["done"],2)
        self.put("forge-workspaces",CID,{"id":CID,"scope":"docs","base":"a"*40,"status":"REVIEW_REQUIRED",
            "plan_status":"DOCUMENT_APPLIED","document_sha256":D})
        self.assertEqual(dashboard(self.root)["candidates"][0]["progress"]["done"],3)
    def test_code_progress_checks_full_digest_and_base(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"chat-ui","base":"a"*40,"status":"REVIEW_REQUIRED",
            "plan_status":"PLAN_READY","developer_status":"CODE_APPLIED_UNTESTED","source_sha256":D,
            "test_source_sha256":D,"test_status":"KOTLIN_TESTED","test_log":"KOTLIN_CONTRACT_PASS 23"})
        rel={"candidate":CID,"base":"a"*40,"status":"APK_BUILT_SIGNATURE_VERIFIED","package":"com.nexus.os.preview",
            "apk_sha256":D,"signer_sha256":D,"source_sha256":D[:12]+"e"*52}
        self.put("release-candidates",RID,rel)
        self.assertEqual(dashboard(self.root)["candidates"][0]["progress"]["done"],4)
        self.put("release-candidates",RID,{**rel,"source_sha256":D})
        result=dashboard(self.root)
        self.assertEqual(result["candidates"][0]["progress"]["done"],6)
        self.assertNotIn("_source",result["candidates"][0])
        self.assertNotIn("_base",result["releases"][0])
        self.put("release-candidates",RID,{**rel,"source_sha256":D,"base":"b"*40})
        self.assertEqual(dashboard(self.root)["candidates"][0]["progress"]["done"],4)
    def test_mismatched_evidence(self):
        self.put("forge-workspaces",CID,{"id":CID,"scope":"chat-ui","base":"a"*40,
            "status":"REVIEW_REQUIRED","source_sha256":D,"test_source_sha256":"e"*64,
            "test_status":"KOTLIN_TESTED"})
        self.assertEqual(dashboard(self.root)["candidates"][0]["test"],"EVIDENCE_MISMATCH")
    def test_invalid(self):
        self.put("release-candidates",RID,{"candidate":"wrong"})
        result=dashboard(self.root)
        self.assertEqual(result["invalid_records"],1);self.assertEqual(result["releases"],[])
    def test_symlink(self):
        p=self.root/"forge-workspaces"/CID;p.mkdir(parents=True)
        target=self.root/"secret";target.write_text("{}")
        (p/"manifest.json").symlink_to(target)
        self.assertEqual(dashboard(self.root)["invalid_records"],1)

if __name__=="__main__":unittest.main()
