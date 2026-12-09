import hashlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from nexus_projects import Projects
from nexus_code_engine import CodeEngine


class CodeEngineTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root=Path(tmp.name)
        self.checkout=root/"checkout"
        self.checkout.mkdir()
        self.projects=Projects(self.checkout,root/"projects-v1")
        self.projects.create("demo")
        self.file=root/"projects-v1"/"demo"/"main.py"
        self.original=self.file.read_bytes()
        self.base=hashlib.sha256(self.original).hexdigest()
        self.text="print('updated')\n"
        self.allowed=True
        self.now=1
        self.engine=CodeEngine(self.projects,lambda:self.allowed,lambda:self.now)

    def preview(self):
        return self.engine.preview("demo","main.py",self.base,self.text)

    def apply(self,review,text=None):
        return self.engine.apply(review["ticket"],"demo","main.py",self.base,self.text if text is None else text)

    def test_preview_has_no_write(self):
        review=self.preview()
        self.assertIn("+print('updated')",review["diff"])
        self.assertFalse(review["applied"])
        self.assertEqual(self.file.read_bytes(),self.original)
        self.assertEqual(list(self.file.parent.glob(".nexus-edit-*")),[])

    def test_apply_exact_review_and_backup(self):
        review=self.preview()
        result=self.apply(review)
        self.assertTrue(result["applied"])
        self.assertFalse(result["executed"])
        self.assertEqual(self.file.read_text(),self.text)
        self.assertEqual((self.file.parent/result["backup"]).read_bytes(),self.original)
        self.assertEqual(result["sha256"],review["new_sha256"])
        with self.assertRaises(ValueError):
            self.apply(review)

    def test_modified_proposal_rejected(self):
        review=self.preview()
        with self.assertRaisesRegex(ValueError,"CODE_APPROVAL_STALE"):
            self.apply(review,"print('different')\n")
        self.assertEqual(self.file.read_bytes(),self.original)

    def test_stale_file_rejected(self):
        review=self.preview()
        self.file.write_text("print('external edit')\n")
        with self.assertRaisesRegex(ValueError,"CODE_STALE"):
            self.apply(review)
        self.assertEqual(self.file.read_text(),"print('external edit')\n")

    def test_expired_review(self):
        review=self.preview()
        self.now=301
        with self.assertRaisesRegex(ValueError,"CODE_APPROVAL_STALE"):
            self.apply(review)
        self.assertEqual(self.file.read_bytes(),self.original)

    def test_invalid_syntax_and_size(self):
        for text in ("if True\n","x"*8193,"print(1)\0"):
            with self.subTest(text=text[:20]),self.assertRaises(ValueError):
                self.engine.preview("demo","main.py",self.base,text)
        self.assertEqual(self.file.read_bytes(),self.original)

    def test_checkout_and_other_targets_denied(self):
        for project,path in (("nexus-current","main.py"),("demo","../main.py"),("demo","other.py")):
            with self.subTest(project=project,path=path),self.assertRaises(ValueError):
                self.engine.preview(project,path,self.base,self.text)

    def test_permission_revoked(self):
        review=self.preview()
        self.allowed=False
        with self.assertRaisesRegex(ValueError,"CODE_DENIED"):
            self.apply(review)
        self.assertEqual(self.file.read_bytes(),self.original)

    def test_symlink_denied(self):
        self.file.unlink()
        target=self.checkout/"main.py"
        target.write_bytes(self.original)
        self.file.symlink_to(target)
        with self.assertRaises(OSError):
            self.preview()
        self.assertEqual(target.read_bytes(),self.original)

    def test_backup_limit(self):
        review=self.preview()
        with patch("nexus_code_engine.MAX_BACKUPS",0):
            with self.assertRaisesRegex(ValueError,"CODE_BACKUP_LIMIT"):
                self.apply(review)
        self.assertEqual(self.file.read_bytes(),self.original)

    def test_replacement_failure_retains_original(self):
        review=self.preview()
        with patch("nexus_code_engine.os.replace",side_effect=OSError("fixture")):
            with self.assertRaises(OSError):
                self.apply(review)
        self.assertEqual(self.file.read_bytes(),self.original)
        backups=list(self.file.parent.glob(".nexus-edit-*.bak"))
        self.assertEqual(len(backups),1)
        self.assertEqual(backups[0].read_bytes(),self.original)
        self.assertEqual(list(self.file.parent.glob(".nexus-edit-*.tmp")),[])


if __name__=="__main__":
    unittest.main()
