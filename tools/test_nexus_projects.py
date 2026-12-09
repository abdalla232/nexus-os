import hashlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from nexus_projects import Projects


class ProjectsTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root=Path(tmp.name)
        self.checkout=self.root/"checkout"
        self.checkout.mkdir()
        self.workspace=self.root/"projects-v1"
        self.engine=Projects(self.checkout,self.workspace)

    def test_catalog_does_not_create(self):
        self.assertEqual(self.engine.catalog()["projects"][0]["id"],"nexus-current")
        self.assertFalse(self.workspace.exists())

    def test_starter_and_digest(self):
        result=self.engine.create("demo")
        self.assertFalse(result["executed"])
        rows=self.engine.tree("demo","")["entries"]
        self.assertEqual({row["name"] for row in rows},{"main.py","README.md"})
        data=self.engine.read("demo","main.py")
        raw=(self.workspace/"demo"/"main.py").read_bytes()
        self.assertEqual(data["sha256"],hashlib.sha256(raw).hexdigest())
        self.assertEqual(data["text"],raw.decode())
        self.assertTrue(data["local_preview_only"])

    def test_duplicate_never_overwrites(self):
        self.engine.create("demo")
        source=self.workspace/"demo"/"main.py"
        source.write_text("owner code")
        with self.assertRaises(FileExistsError):
            self.engine.create("demo")
        self.assertEqual(source.read_text(),"owner code")

    def test_invalid_slug(self):
        for name in ("../escape","/tmp/demo",".hidden","nexus-current","UPPER",""):
            with self.subTest(name=name), self.assertRaises(ValueError):
                self.engine.create(name)
        self.assertFalse(self.workspace.exists())

    def test_traversal_and_exclusions(self):
        for path in ("../outside.py","/tmp/example.py",".git/config","secrets/a.py","a//b.py","local.properties","api_key.txt"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                self.engine.read("nexus-current",path)

    def test_symlinks_not_followed(self):
        outside=self.root/"outside"
        outside.mkdir()
        (outside/"main.py").write_text("outside")
        (self.checkout/"external").symlink_to(outside,target_is_directory=True)
        (self.checkout/"link.py").symlink_to(outside/"main.py")
        self.assertEqual(self.engine.tree("nexus-current","")["entries"],[])
        for path in ("link.py","external/main.py"):
            with self.assertRaises(OSError):
                self.engine.read("nexus-current",path)

    def test_large_binary_and_hardlink_rejected(self):
        (self.checkout/"large.py").write_bytes(b"x"*16385)
        (self.checkout/"binary.txt").write_bytes(b"\0")
        (self.checkout/"invalid.txt").write_bytes(b"\xff")
        source=self.root/"outside.py"
        source.write_text("outside")
        (self.checkout/"hard.py").hardlink_to(source)
        for path in ("large.py","binary.txt","invalid.txt","hard.py"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                self.engine.read("nexus-current",path)

    def test_bounded_listing(self):
        for name in ("a.py","b.py","c.py"):
            (self.checkout/name).write_text("pass")
        with patch("nexus_projects.MAX_ENTRIES",2):
            data=self.engine.tree("nexus-current","")
        self.assertEqual(len(data["entries"]),2)
        self.assertFalse(data["complete"])

    def test_project_limit(self):
        with patch("nexus_projects.MAX_PROJECTS",1):
            self.engine.create("one")
            with self.assertRaises(ValueError):
                self.engine.create("two")
        self.assertFalse((self.workspace/"two").exists())

    def test_workspace_symlink_denied(self):
        outside=self.root/"outside"
        outside.mkdir()
        self.workspace.symlink_to(outside,target_is_directory=True)
        with self.assertRaises(OSError):
            self.engine.create("demo")
        self.assertEqual(list(outside.iterdir()),[])


if __name__=="__main__":
    unittest.main()
