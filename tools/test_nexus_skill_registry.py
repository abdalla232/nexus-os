import hashlib
import os
import tempfile
import unittest
from pathlib import Path

from nexus_skill_registry import MAX_BYTES, catalog, detail


class SkillRegistryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.allowed = ("test-skill", "missing")
        self.path = self.root / ".agents/skills/test-skill/SKILL.md"
        self.path.parent.mkdir(parents=True)
        self.raw = b'---\nname: test-skill\ndescription: "Review code"\ndisable-model-invocation: true\n---\nReview only.\n'
        self.path.write_bytes(self.raw)
        self.sha = hashlib.sha256(self.raw).hexdigest()

    def test_metadata_only_and_missing(self):
        rows = catalog(self.root, self.allowed)["skills"]
        self.assertEqual(rows[0]["description"], "Review code")
        self.assertTrue(rows[0]["manual_only"])
        self.assertNotIn("content", rows[0])
        self.assertEqual(rows[0]["sha256"], self.sha)
        self.assertEqual(rows[1]["status"], "MISSING")

    def test_review_exact_bytes(self):
        row = detail(self.root, self.allowed, {"id": "test-skill", "sha256": self.sha})
        self.assertEqual(row["content"].encode(), self.raw)
        self.path.write_text("Changed")
        with self.assertRaisesRegex(ValueError, "SKILL_CHANGED"):
            detail(self.root, self.allowed, {"id": "test-skill", "sha256": self.sha})

    def test_unknown_id_and_invalid_request(self):
        for value in (None, {}, {"id": "../other", "sha256": self.sha},
                      {"id": "test-skill", "sha256": "x"},
                      {"id": "test-skill", "sha256": self.sha, "path": "/tmp"}):
            with self.subTest(value=value), self.assertRaises(ValueError):
                detail(self.root, self.allowed, value)

    def test_file_symlink(self):
        self.path.unlink()
        target = self.root / "other.md"
        target.write_bytes(self.raw)
        self.path.symlink_to(target)
        self.assertEqual(catalog(self.root, self.allowed)["skills"][0]["status"], "UNAVAILABLE")

    def test_directory_symlink(self):
        self.path.unlink()
        self.path.parent.rmdir()
        outside = self.root / "other"
        outside.mkdir()
        (outside / "SKILL.md").write_bytes(self.raw)
        self.path.parent.symlink_to(outside, target_is_directory=True)
        self.assertEqual(catalog(self.root, self.allowed)["skills"][0]["status"], "UNAVAILABLE")

    def test_nonregular_and_invalid_content(self):
        for raw in (b"", b"x" * (MAX_BYTES + 1), b"\x00", b"\xff"):
            self.path.write_bytes(raw)
            self.assertEqual(catalog(self.root, self.allowed)["skills"][0]["status"], "UNAVAILABLE")
        self.path.unlink()
        os.mkfifo(self.path)
        self.assertEqual(catalog(self.root, self.allowed)["skills"][0]["status"], "UNAVAILABLE")


if __name__ == "__main__":
    unittest.main()
