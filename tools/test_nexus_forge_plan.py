import unittest
from nexus_forge_plan import planning_prompt,make_plan,MAX_PLAN

DATA={"task":"Write a development note","scope":"docs","base":"a"*40}

class FakeEngine:
    def __init__(self):self.closed=False
    def chat(self,prompt,emit):
        emit({"type":"delta","text":"Plan"})
        emit({"type":"done"})
    def close(self):self.closed=True

class PlanTests(unittest.TestCase):
    def test_metadata(self):
        p=planning_prompt(DATA)
        self.assertIn("docs/FORGE_NOTES.md",p)
        self.assertNotIn("GuardianPanel.kt",p)
        self.assertIn(DATA["base"],p)
    def test_success(self):
        e=FakeEngine()
        self.assertEqual(make_plan(DATA,lambda:e),"Plan")
        self.assertTrue(e.closed)
    def test_incomplete(self):
        e=FakeEngine()
        e.chat=lambda p,emit:emit({"type":"delta","text":"Partial"})
        with self.assertRaises(RuntimeError):make_plan(DATA,lambda:e)
        self.assertTrue(e.closed)
    def test_limit(self):
        e=FakeEngine()
        e.chat=lambda p,emit:emit({"type":"delta","text":"x"*(MAX_PLAN+1)})
        with self.assertRaises(ValueError):make_plan(DATA,lambda:e)
        self.assertTrue(e.closed)

if __name__=="__main__":unittest.main()
