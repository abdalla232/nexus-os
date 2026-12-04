import unittest
from nexus_forge_reviewer import BASELINE,reference_source,review,verify_backend

class ReviewerTests(unittest.TestCase):
    def test_reference(self):
        self.assertEqual(review(BASELINE,reference_source()),(True,"STATIC_CONTRACT_MATCH"))
    def test_previous_whitespace_bug(self):
        bad=BASELINE.replace("trimEnd('\\r')","trimStart()")
        self.assertFalse(review(BASELINE,bad)[0])
    def test_extra_code(self):
        self.assertFalse(review(BASELINE,reference_source()+"// extra\n")[0])
    def test_baseline_change(self):
        self.assertFalse(review(BASELINE+"\n",reference_source())[0])
    def test_backend(self):
        self.assertEqual(verify_backend(),(True,10))

if __name__=="__main__":unittest.main()
