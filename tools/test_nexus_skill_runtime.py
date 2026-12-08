import hashlib
import tempfile
import unittest
from pathlib import Path
from nexus_skill_runtime import RuntimeRegistry, digest, execute, validate, MAX_INPUT

def manifest(name="text-inspector", steps=None):
    return {"schema":"nexus-skill-runtime-v1","id":name,"description":"Inspect text","steps":steps or ["line_count","word_count","sha256","json_validate","json_keys"],"dependencies":[]}

class RuntimeTests(unittest.TestCase):
    def test_actual_execution(self):
        raw='{"first": 1, "second": 2}'
        result=execute(manifest(),raw)
        self.assertEqual(result["status"],"COMPLETED")
        self.assertEqual(result["results"]["line_count"],1)
        self.assertEqual(result["results"]["word_count"],4)
        self.assertEqual(result["results"]["sha256"],hashlib.sha256(raw.encode()).hexdigest())
        self.assertTrue(result["results"]["json_validate"])
        self.assertEqual(result["results"]["json_keys"]["keys"],["first","second"])

    def test_invalid_operations_and_dependencies(self):
        for bad in (dict(manifest(),steps=["shell"]),dict(manifest(),dependencies=["requests"]),
                    dict(manifest(),id="../x"),dict(manifest(),steps=["sha256","sha256"]),
                    dict(manifest(),command="echo x"),dict(manifest(),schema="wrong")):
            with self.subTest(bad=bad),self.assertRaises(ValueError):
                validate(bad)

    def test_input_limits_and_invalid_json(self):
        with self.assertRaises(ValueError):
            execute(manifest(),"x"*(MAX_INPUT+1))
        self.assertFalse(execute(manifest(),"NaN")["results"]["json_validate"])
        self.assertFalse(execute(manifest(),"["*1500)["results"]["json_validate"])
        self.assertEqual(execute(manifest(),"[]")["results"]["json_keys"]["error"],"JSON_OBJECT_REQUIRED")

    def test_install_persistence_and_remove(self):
        with tempfile.TemporaryDirectory() as tmp:
            m=manifest();h=digest(m)
            r=RuntimeRegistry(tmp);r.install(m,h,None)
            fresh=RuntimeRegistry(tmp)
            self.assertEqual(fresh.list()[0]["sha256"],h)
            self.assertEqual(fresh.run(m["id"],h,"hello")["results"]["word_count"],1)
            fresh.remove(m["id"],h)
            self.assertEqual(RuntimeRegistry(tmp).list(),[])

    def test_pinned_replacement(self):
        with tempfile.TemporaryDirectory() as tmp:
            r=RuntimeRegistry(tmp);m=manifest();h=digest(m);r.install(m,h,None)
            other=manifest(steps=["sha256"]);new=digest(other)
            for expected,previous in ((h,h),(new,None)):
                with self.assertRaises(ValueError):
                    r.install(other,expected,previous)
            r.install(other,new,h)
            with self.assertRaises(ValueError):
                r.run(m["id"],h,"test")
            self.assertEqual(r.run(m["id"],new,"test")["sha256"],new)

    def test_corrupt_registry_not_overwritten(self):
        with tempfile.TemporaryDirectory() as tmp:
            r=RuntimeRegistry(tmp);r.path.write_text("corrupt")
            with self.assertRaises(ValueError):
                r.install(manifest(),digest(manifest()),None)
            self.assertEqual(r.path.read_text(),"corrupt")

    def test_symlink_refused(self):
        with tempfile.TemporaryDirectory() as tmp:
            r=RuntimeRegistry(tmp);target=Path(tmp)/"other.json";target.write_text("[]");r.path.symlink_to(target)
            with self.assertRaises(OSError):
                r.list()
            self.assertEqual(target.read_text(),"[]")

if __name__=="__main__":
    unittest.main()
