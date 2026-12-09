"""Manual local source edits; never execute code or edit the Nexus checkout."""
import ast
import difflib
import hashlib
import os
import re
import secrets
import stat
import time
from nexus_projects import SLUG, FILE_FLAGS

FILES = {"main.py","README.md"}
MAX_BYTES = 8192
MAX_LINES = 1000
MAX_BACKUPS = 8
TICKET_TTL = 300
DIGEST = re.compile(r"[a-f0-9]{64}\Z")
BACKUP = re.compile(r"\.nexus-edit-(?:main\.py|README\.md)-[a-f0-9]{32}\.bak\Z")


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def validate_text(text):
    if not isinstance(text,str) or len(text)>MAX_BYTES:
        raise ValueError("CODE_SIZE")
    raw=text.encode("utf-8")
    if len(raw)>MAX_BYTES or len(text.splitlines())>MAX_LINES:
        raise ValueError("CODE_SIZE")
    if any(ord(c)<32 and c not in "\n\t" for c in text) or "\x7f" in text:
        raise ValueError("CODE_TEXT")
    return raw


class CodeEngine:
    # Called only under the bridge's existing shared lock.
    def __init__(self,projects,allowed,clock=time.monotonic):
        self.projects,self.allowed,self.clock=projects,allowed,clock
        self.pending=None

    def _target(self,project,path,base):
        if (not isinstance(project,str) or not SLUG.fullmatch(project) or project=="nexus-current"
                or not isinstance(path,str) or path not in FILES
                or not isinstance(base,str) or not DIGEST.fullmatch(base)):
            raise ValueError("CODE_TARGET")
        if not self.allowed():
            raise ValueError("CODE_DENIED")

    def _read(self,fd,path):
        handle=os.open(path,FILE_FLAGS,dir_fd=fd)
        with os.fdopen(handle,"rb") as stream:
            info=os.fstat(stream.fileno())
            if (not stat.S_ISREG(info.st_mode) or info.st_uid!=os.getuid()
                    or info.st_nlink!=1 or stat.S_IMODE(info.st_mode)!=0o600 or info.st_size>MAX_BYTES):
                raise ValueError("CODE_FILE_POLICY")
            raw=stream.read(MAX_BYTES+1)
        text=raw.decode("utf-8")
        validate_text(text)
        return raw,(info.st_dev,info.st_ino)

    def _directory(self,fd):
        info=os.fstat(fd)
        if info.st_uid!=os.getuid() or info.st_mode&0o077:
            raise ValueError("CODE_DIRECTORY_POLICY")

    def _new(self,path,text):
        raw=validate_text(text)
        if path=="main.py":
            try:
                ast.parse(text,filename="main.py")
            except (SyntaxError,ValueError,RecursionError) as exc:
                raise ValueError("CODE_SYNTAX") from exc
        return raw

    def preview(self,project,path,base,text):
        self.pending=None
        self._target(project,path,base)
        proposed=self._new(path,text)
        with self.projects._project(project) as fd:
            self._directory(fd)
            original,_=self._read(fd,path)
        if digest(original)!=base:
            raise ValueError("CODE_STALE")
        if proposed==original:
            raise ValueError("CODE_UNCHANGED")
        diff="\n".join(difflib.unified_diff(original.decode().split("\n"),text.split("\n"),
                    fromfile="before/"+path,tofile="after/"+path,lineterm=""))
        if len(diff.encode("utf-8"))>32768:
            raise ValueError("CODE_DIFF_LIMIT")
        if not self.allowed():
            raise ValueError("CODE_DENIED")
        token=secrets.token_hex(16)
        new=digest(proposed)
        self.pending=(token,project,path,base,new,self.clock()+TICKET_TTL)
        return {"ticket":token,"id":project,"path":path,"base_sha256":base,"new_sha256":new,
                "diff":diff,"syntax_checked":path=="main.py","expires_in":TICKET_TTL,"applied":False}

    def apply(self,ticket,project,path,base,text):
        self._target(project,path,base)
        proposed=self._new(path,text)
        pending,self.pending=self.pending,None
        if pending is None or pending[:5]!=(ticket,project,path,base,digest(proposed)) or self.clock()>=pending[5]:
            raise ValueError("CODE_APPROVAL_STALE")
        with self.projects._project(project) as fd:
            self._directory(fd)
            original,identity=self._read(fd,path)
            if digest(original)!=base:
                raise ValueError("CODE_STALE")
            count=0
            with os.scandir(fd) as entries:
                for index,entry in enumerate(entries):
                    if index>=320:
                        raise ValueError("CODE_BACKUP_LIMIT")
                    if BACKUP.fullmatch(entry.name):
                        count+=1
            if count>=MAX_BACKUPS:
                raise ValueError("CODE_BACKUP_LIMIT")
            if not self.allowed():
                raise ValueError("CODE_DENIED")
            unique=secrets.token_hex(16)
            backup=".nexus-edit-"+path+"-"+unique+".bak"
            temporary=".nexus-edit-"+unique+".tmp"
            def write_new(name,raw):
                handle=os.open(name,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600,dir_fd=fd)
                with os.fdopen(handle,"wb") as stream:
                    stream.write(raw)
                    stream.flush()
                    os.fsync(stream.fileno())
            # Retain exact original bytes before replacement, even if a later check fails.
            write_new(backup,original)
            os.fsync(fd)
            try:
                write_new(temporary,proposed)
                current,current_identity=self._read(fd,path)
                if current!=original or current_identity!=identity or not self.allowed():
                    raise ValueError("CODE_STALE_OR_DENIED")
                os.replace(temporary,path,src_dir_fd=fd,dst_dir_fd=fd)
                os.fsync(fd)
                after,_=self._read(fd,path)
                if after!=proposed:
                    raise ValueError("CODE_WRITE_UNCONFIRMED")
            finally:
                try: os.unlink(temporary,dir_fd=fd)
                except FileNotFoundError: pass
        return {"id":project,"path":path,"sha256":digest(proposed),"backup":backup,
                "applied":True,"executed":False}
