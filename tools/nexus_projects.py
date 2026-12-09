"""Owner-managed Nexus project workspaces. No arbitrary paths, code execution or edits."""
import contextlib
import hashlib
import os
import re
import stat
from pathlib import Path

SLUG = re.compile(r"[a-z][a-z0-9-]{0,39}\Z")
PART = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,79}\Z")
EXTENSIONS = {".py",".kt",".kts",".md",".txt",".xml",".toml"}
DENY = {"local.properties","gradle.properties","credentials.txt","secrets.txt"}
EXCLUDED = {"build","node_modules","__pycache__","vendor","venv","dist","cache","secrets","credentials"}
MAX_PROJECTS = 8
MAX_ENTRIES = 80
MAX_SCAN = 320
MAX_FILE = 16384
DIR_FLAGS = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
FILE_FLAGS = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK


def parts(relative):
    if not isinstance(relative,str) or len(relative)>400:
        raise ValueError("PROJECT_PATH")
    if relative == "":
        return []
    items=relative.split("/")
    if len(items)>8 or any(not PART.fullmatch(p) or p.lower() in EXCLUDED or p.lower() in DENY for p in items):
        raise ValueError("PROJECT_PATH")
    return items


def visible_file(name):
    low=name.lower()
    return (PART.fullmatch(name) is not None and low not in DENY
            and not any(word in low for word in ("secret","credential","password","token","private_key","api_key"))
            and Path(name).suffix.lower() in EXTENSIONS)


@contextlib.contextmanager
def directory_at(root, components=()):
    fd=os.open(root,DIR_FLAGS)
    try:
        for component in components:
            child=os.open(component,DIR_FLAGS,dir_fd=fd)
            os.close(fd)
            fd=child
        yield fd
    finally:
        os.close(fd)


class Projects:
    def __init__(self,checkout,workspace):
        self.checkout=Path(checkout)
        self.workspace=Path(workspace)

    def _workspace(self,create=False):
        # The parent is the existing Nexus-owned builder directory, never owner input.
        if create:
            self.workspace.mkdir(mode=0o700,exist_ok=True)
        fd=os.open(self.workspace,DIR_FLAGS)
        try:
            info=os.fstat(fd)
            if info.st_uid!=os.getuid() or info.st_mode&0o077:
                raise ValueError("PROJECT_WORKSPACE_PERMISSIONS")
        finally:
            os.close(fd)
        return self.workspace

    def _names(self,fd):
        names=[]
        with os.scandir(fd) as entries:
            for index,entry in enumerate(entries):
                if index>=MAX_SCAN:
                    raise ValueError("PROJECT_CATALOG_LIMIT")
                if SLUG.fullmatch(entry.name) and entry.name!="nexus-current" and entry.is_dir(follow_symlinks=False):
                    names.append(entry.name)
        if len(names)>MAX_PROJECTS:
            raise ValueError("PROJECT_CATALOG_LIMIT")
        return sorted(names)

    def catalog(self):
        try:
            with directory_at(self._workspace()) as fd:
                names=self._names(fd)
        except FileNotFoundError:
            names=[]
        return {"schema":"nexus-projects-v1","projects":[{"id":"nexus-current","kind":"CHECKOUT","writable":False}]
                +[{"id":name,"kind":"WORKSPACE","writable":False} for name in names]}

    @contextlib.contextmanager
    def _project(self,identifier,components=()):
        if identifier=="nexus-current":
            with directory_at(self.checkout,components) as fd:
                yield fd
            return
        if not isinstance(identifier,str) or not SLUG.fullmatch(identifier):
            raise ValueError("PROJECT_ID")
        with directory_at(self._workspace(),[identifier,*components]) as fd:
            yield fd

    def create(self,name):
        if not isinstance(name,str) or not SLUG.fullmatch(name) or name=="nexus-current":
            raise ValueError("PROJECT_ID")
        with directory_at(self._workspace(create=True)) as parent:
            if len(self._names(parent))>=MAX_PROJECTS:
                raise ValueError("PROJECT_LIMIT")
            os.mkdir(name,mode=0o700,dir_fd=parent)
            # Exclusive creation: never overwrite existing files or projects.
            fd=os.open(name,DIR_FLAGS,dir_fd=parent)
            with contextlib.ExitStack() as stack:
                stack.callback(os.close,fd)
                for filename,content in (
                    ("README.md","# "+name+"\n\nNexus Python starter project.\n"),
                    ("main.py",'def main():\n    print("Hello from Nexus")\n\nif __name__ == "__main__":\n    main()\n'),
                ):
                    handle=os.open(filename,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600,dir_fd=fd)
                    with os.fdopen(handle,"w",encoding="utf-8") as out:
                        out.write(content)
                        out.flush()
                        os.fsync(out.fileno())
                os.fsync(fd)
            os.fsync(parent)
        return {"id":name,"kind":"WORKSPACE","created":True,"executed":False}

    def tree(self,identifier,relative):
        components=parts(relative)
        rows=[]
        complete=True
        with self._project(identifier,components) as fd:
            with os.scandir(fd) as entries:
                for index,entry in enumerate(entries):
                    if index>=MAX_SCAN or len(rows)>=MAX_ENTRIES:
                        complete=False
                        break
                    name=entry.name
                    if not PART.fullmatch(name) or name.lower() in EXCLUDED or name.lower() in DENY:
                        continue
                    if entry.is_dir(follow_symlinks=False):
                        if len(components)<8:
                            rows.append({"name":name,"kind":"DIRECTORY"})
                    elif len(components)<8 and visible_file(name) and entry.is_file(follow_symlinks=False):
                        info=entry.stat(follow_symlinks=False)
                        rows.append({"name":name,"kind":"FILE","bytes":info.st_size,"readable":info.st_size<=MAX_FILE and info.st_nlink==1})
        rows.sort(key=lambda item:(item["kind"]!="DIRECTORY",item["name"].lower(),item["name"]))
        return {"id":identifier,"path":relative,"entries":rows,"complete":complete}

    def read(self,identifier,relative):
        components=parts(relative)
        if not components or not visible_file(components[-1]):
            raise ValueError("PROJECT_FILE_TYPE")
        with self._project(identifier,components[:-1]) as fd:
            handle=os.open(components[-1],FILE_FLAGS,dir_fd=fd)
            with os.fdopen(handle,"rb") as stream:
                info=os.fstat(stream.fileno())
                if not stat.S_ISREG(info.st_mode) or info.st_size>MAX_FILE or info.st_nlink!=1:
                    raise ValueError("PROJECT_FILE_LIMIT")
                raw=stream.read(MAX_FILE+1)
        if len(raw)>MAX_FILE or b"\0" in raw:
            raise ValueError("PROJECT_FILE_LIMIT")
        content=raw.decode("utf-8",errors="strict")
        return {"id":identifier,"path":relative,"bytes":len(raw),"sha256":hashlib.sha256(raw).hexdigest(),
                "text":content,"local_preview_only":True}
