import hashlib
import tempfile
import unittest
from pathlib import Path
from nexus_recovery import parse_pm, read_apk, compare

class RecoveryTests(unittest.TestCase):
    def test_package_path(self):
        self.assertEqual(parse_pm("package:/data/app/abc/base.apk\n"),Path("/data/app/abc/base.apk"))
    def test_bad_paths(self):
        for s in ("", "package:/sdcard/base.apk", "package:/data/app/a/base.apk\npackage:/data/app/a/split.apk", "package:/data/app/../base.apk"):
            with self.assertRaises(ValueError):parse_pm(s)
    def test_copy(self):
        with tempfile.TemporaryDirectory() as d:
            source=Path(d)/"source.apk";target=Path(d)/"target.apk"
            source.write_bytes(b"test apk bytes")
            expected=hashlib.sha256(source.read_bytes()).hexdigest()
            self.assertEqual(read_apk(source,target),expected)
            self.assertEqual(read_apk(target),expected)
            with self.assertRaises(FileExistsError):read_apk(source,target)
    def test_symlink(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"real";p.write_bytes(b"x")
            q=Path(d)/"link";q.symlink_to(p)
            with self.assertRaises(OSError):read_apk(q)
    def test_compare(self):
        record={"apk_sha256":"a","signer_sha256":"b"}
        compare("a","b",record)
        for a,b in (("x","b"),("a","x"),("a",None)):
            with self.assertRaises(ValueError):compare(a,b,record)

if __name__=="__main__":unittest.main()
