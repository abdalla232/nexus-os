import unittest
from nexus_agent import local_answer,parse_proposal
class RouteTests(unittest.TestCase):
    def test_exact(self):
        for prompt,script in [
            ("/check python","python_check"),
            ("نفذ اختبار Python وتأكد من سلامة البيئة.","python_check"),
            ("افحص توفر جميع أدوات Termux المثبتة.","tools_check"),
            ("نفذ اختبار الكتابة والقراءة في مساحة عمل مؤقتة.","workspace_check")]:
            self.assertEqual(parse_proposal(local_answer(prompt)),script)
    def test_reject_other_text(self):
        for prompt in ("لا تفحص Python","اشرح Python","/check python; ls"):
            self.assertIsNone(local_answer(prompt))
if __name__=="__main__":unittest.main()
