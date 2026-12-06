import tempfile
import unittest
from pathlib import Path
from nexus_pairing import Pairing, init_key, load_key, mac

class PairingTests(unittest.TestCase):
    def test_owner_only_and_no_overwrite(self):
        with tempfile.TemporaryDirectory() as root:
            path=Path(root)/"private"/"pairing.key"
            key=init_key(path)
            self.assertEqual(load_key(path),key)
            self.assertEqual(path.stat().st_mode & 0o777,0o600)
            with self.assertRaises(FileExistsError):
                init_key(path)
            path.chmod(0o644)
            with self.assertRaises(ValueError):
                load_key(path)
    def test_boot_and_client_nonce_binding(self):
        key="01"*32
        a,b=Pairing(key),Pairing(key)
        nonce="ab"*32
        reply=a.challenge(nonce)
        self.assertEqual(reply["proof"],mac(key,"nexus-server-v1:"+a.boot+":"+nonce))
        self.assertNotEqual(reply["proof"],a.challenge("cd"*32)["proof"])
        self.assertNotEqual(a.bearer,b.bearer)
        self.assertNotEqual(a.bearer,reply["proof"])
        self.assertNotIn(key,str(reply))
        self.assertNotIn(a.bearer,str(reply))
        with self.assertRaises(ValueError):
            a.challenge("invalid")

if __name__=="__main__":
    unittest.main()
