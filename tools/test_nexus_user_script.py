import hashlib
import json
import tempfile
import unittest
from pathlib import Path
from nexus_user_script import load_bundle,safe_display

class BundleTests(unittest.TestCase):
    def bundle(self, path, code="print('NEXUS OS ONLINE')", kind="Python"):
        d={"format":"nexus-script-v1","name":"Test","kind":kind,"content":code,
           "sha256":hashlib.sha256(code.encode()).hexdigest()}
        path.write_text(json.dumps(d))
        return d
    def test_roundtrip(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"script.json"
            d=self.bundle(p)
            self.assertEqual(load_bundle(p),(d,d["content"].encode()))
    def test_tamper(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"script.json"
            d=self.bundle(p);d["content"]="modified"
            p.write_text(json.dumps(d))
            with self.assertRaises(ValueError):load_bundle(p)
    def test_skill_not_executable(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"script.json"
            self.bundle(p,kind="Skill")
            with self.assertRaises(ValueError):load_bundle(p)
    def test_no_symlink(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"script.json";self.bundle(p)
            link=Path(temp)/"alias.json";link.symlink_to(p)
            with self.assertRaises(OSError):load_bundle(link)
    def test_controls(self):
        self.assertEqual(safe_display("hi\x1b\u202e"),"hi\\x1b\\u202e")
if __name__=="__main__":unittest.main()
