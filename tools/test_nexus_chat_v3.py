import unittest
import uuid
import nexus_chat_v3 as v3

class Validation(unittest.TestCase):
    def data(self):
        return {"id":str(uuid.uuid4()),"session":str(uuid.uuid4()),"prompt":"hello","history":[],"model":"example","effort":"low","tier":"default"}
    def test_valid(self):
        d=self.data()
        self.assertEqual(v3.validate(d),d)
    def test_bad_id(self):
        d=self.data();d["id"]="bad"
        with self.assertRaises(ValueError):v3.validate(d)
    def test_bad_history(self):
        d=self.data();d["history"]=[{"user":"hi"}]
        with self.assertRaises(ValueError):v3.validate(d)
    def test_history_bound(self):
        d=self.data();d["history"]=[{"user":"hi","assistant":"ok"}]*13
        with self.assertRaises(ValueError):v3.validate(d)
    def test_bad_prompt(self):
        d=self.data();d["prompt"]=" "
        with self.assertRaises(ValueError):v3.validate(d)

if __name__=="__main__":unittest.main()
