"""Opt-in lab pairing. Long-term secret stays in private app/Termux storage."""
import hashlib
import hmac
import os
import re
import secrets
import stat
import sys
from pathlib import Path

KEY_PATH=Path.home()/"nexus-builder"/"connection-data"/"pairing.key"
HEX=re.compile(r"[0-9a-f]{64}")


def load_key(path=KEY_PATH):
    path=Path(path)
    if path.parent.is_symlink():
        raise ValueError("Invalid pairing directory")
    fd=os.open(path,os.O_RDONLY|os.O_NOFOLLOW)
    with os.fdopen(fd,"r",encoding="ascii") as f:
        meta=os.fstat(f.fileno())
        if not stat.S_ISREG(meta.st_mode) or meta.st_uid!=os.getuid() or meta.st_mode&0o077:
            raise ValueError("Pairing key must be owner-only")
        value=f.read(66).strip()
    if not HEX.fullmatch(value):
        raise ValueError("Invalid pairing key")
    return value


def init_key(path=KEY_PATH):
    path=Path(path)
    path.parent.mkdir(mode=0o700,parents=True,exist_ok=True)
    if path.parent.is_symlink() or path.parent.stat().st_mode&0o077:
        raise ValueError("Pairing directory must be owner-only")
    key=secrets.token_hex(32)
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
    with os.fdopen(fd,"w",encoding="ascii") as f:
        f.write(key+"\n")
        f.flush()
        os.fsync(f.fileno())
    return key


def mac(key,message):
    return hmac.new(bytes.fromhex(key),message.encode("ascii"),hashlib.sha256).hexdigest()


class Pairing:
    def __init__(self,key):
        if not HEX.fullmatch(key):
            raise ValueError("Invalid pairing key")
        self.key=key
        self.boot=secrets.token_hex(32)
        self.bearer=mac(key,"nexus-bearer-v1:"+self.boot)
    def challenge(self,client):
        if not isinstance(client,str) or not HEX.fullmatch(client):
            raise ValueError("Invalid challenge")
        return {"version":1,"boot":self.boot,
                "proof":mac(self.key,"nexus-server-v1:"+self.boot+":"+client)}


if __name__=="__main__":
    if sys.argv[1:]!=["init"]:
        raise SystemExit("Usage: python tools/nexus_pairing.py init")
    try:
        print("Private one-time setup code (enter only inside your Nexus app):")
        print(init_key())
    except FileExistsError:
        raise SystemExit("Already configured. Do not overwrite an existing pairing key.")
