"""Python side of PY ZIP CONSOLE. Runs inside the :py service process.

Console protocol: every line appended to <run_dir>/console.log is  "<kind>:<text>"
  kinds: o = normal output, e = error, i = info, c = echoed input
stdin: the UI appends lines to <run_dir>/stdin.txt, input() polls that file.
"""
import io
import os
import re
import sys
import time
import hashlib
import runpy
import threading
import traceback
import urllib.request
import zipfile
import json

_lock = threading.Lock()
_logpath = None


def _emit(kind, text):
    with _lock:
        with open(_logpath, "a", encoding="utf-8") as f:
            for ln in str(text).split("\n"):
                f.write(kind + ":" + ln.replace("\r", "") + "\n")


class _Out(io.TextIOBase):
    def __init__(self, kind):
        self.kind = kind
        self.buf = ""

    def writable(self):
        return True

    def isatty(self):
        return False

    def write(self, s):
        if not isinstance(s, str):
            s = str(s)
        self.buf += s
        if "\n" in self.buf:
            head, self.buf = self.buf.rsplit("\n", 1)
            _emit(self.kind, head)
        return len(s)

    def flush(self):
        if self.buf:
            _emit(self.kind, self.buf)
            self.buf = ""


class _In(io.TextIOBase):
    def __init__(self, path):
        self.path = path
        self.pos = 0

    def readable(self):
        return True

    def isatty(self):
        return False

    def readline(self, size=-1):
        sys.stdout.flush()
        sys.stderr.flush()
        while True:
            try:
                with open(self.path, "rb") as f:
                    f.seek(self.pos)
                    data = f.read()
            except OSError:
                data = b""
            if b"\n" in data:
                line = data.split(b"\n", 1)[0]
                self.pos += len(line) + 1
                return line.decode("utf-8", "replace") + "\n"
            time.sleep(0.1)

    def read(self, size=-1):
        return self.readline()

    def __iter__(self):
        return self

    def __next__(self):
        return self.readline()


def _begin(run_dir):
    global _logpath
    _logpath = os.path.join(run_dir, "console.log")
    running = os.path.join(run_dir, "running")
    with open(running, "w") as f:
        f.write(str(int(time.time() * 1000)))
    return running


def _end(running):
    try:
        os.remove(running)
    except OSError:
        pass


def run(project_dir, entry, run_dir):
    running = _begin(run_dir)
    out, err = _Out("o"), _Out("e")
    sys.stdout, sys.stderr = out, err
    sys.stdin = _In(os.path.join(run_dir, "stdin.txt"))
    libs = os.path.join(project_dir, ".pylibs")
    for p in (libs, project_dir):
        if p not in sys.path:
            sys.path.insert(0, p)
    os.chdir(project_dir)
    os.environ["PYTHONUNBUFFERED"] = "1"
    path = os.path.join(project_dir, entry)
    sys.argv = [path]
    try:
        runpy.run_path(path, run_name="__main__")
        out.flush()
        _emit("i", "[+] Finished (exit code 0)")
    except SystemExit as e:
        out.flush()
        _emit("i", "[*] Exited (code %s)" % (e.code,))
    except BaseException:
        out.flush()
        _emit("e", traceback.format_exc().rstrip())
        _emit("e", "[!] Script crashed")
    finally:
        out.flush()
        err.flush()
        _end(running)


# ---------------------------------------------------------------- installer
def _norm(n):
    return re.sub(r"[-_.]+", "-", n).lower()


def _installed(name):
    from importlib import metadata
    try:
        metadata.version(name)
        return True
    except Exception:
        return False


def _get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "pyzip-console"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()


def _marker_ok(m):
    if "extra" in m:
        return False
    if re.search(r"win32|Windows|darwin|Darwin|cygwin|emscripten", m) and "!=" not in m:
        return False
    for op, v in re.findall(r'python_version\s*([<>=!]+)\s*["\']([\d.]+)["\']', m):
        a = (3, 11)
        b = tuple(int(x) for x in v.split(".") if x.isdigit())
        ok = {"<": a < b, "<=": a <= b, ">": a > b, ">=": a >= b,
              "==": a == b, "!=": a != b}.get(op, True)
        if not ok:
            return False
    return True


def _parse_req(s):
    m = re.match(r"\s*([A-Za-z0-9][A-Za-z0-9._-]*)\s*(\[[^\]]*\])?\s*(.*)$", s)
    if not m:
        return None, None
    spec = m.group(3).split(";")[0]
    pin = re.search(r"==\s*([A-Za-z0-9.!+_-]+)", spec)
    return m.group(1), (pin.group(1) if pin else None)


def _install_one(name, ver, libs, seen):
    key = _norm(name)
    if key in seen:
        return True
    seen.add(key)
    if _installed(name):
        _emit("i", "[=] %s already available" % name)
        return True
    url = "https://pypi.org/pypi/%s/%sjson" % (name, (ver + "/") if ver else "")
    try:
        data = json.loads(_get(url).decode("utf-8"))
    except Exception as e:
        _emit("e", "[!] %s: cannot fetch from PyPI (%s)" % (name, e))
        return False
    wheel = None
    for f in data.get("urls", []):
        if f.get("packagetype") == "bdist_wheel" and f["filename"].endswith("-none-any.whl"):
            wheel = f
            break
    if not wheel:
        _emit("e", "[!] %s: no pure-Python wheel (needs a native build) - skipped" % name)
        return False
    _emit("i", "[*] Installing %s %s" % (name, data["info"].get("version", "")))
    try:
        blob = _get(wheel["url"])
        want = wheel.get("digests", {}).get("sha256")
        if want and hashlib.sha256(blob).hexdigest() != want:
            raise ValueError("checksum mismatch")
        zipfile.ZipFile(io.BytesIO(blob)).extractall(libs)
    except Exception as e:
        _emit("e", "[!] %s: install failed (%s)" % (name, e))
        return False
    import importlib
    importlib.invalidate_caches()
    ok = True
    for d in data["info"].get("requires_dist") or []:
        req, _, marker = d.partition(";")
        if marker and not _marker_ok(marker):
            continue
        dn, dv = _parse_req(req)
        if dn and not _install_one(dn, None, libs, seen):
            ok = False
    return ok


def install(project_dir, run_dir):
    running = _begin(run_dir)
    try:
        req = os.path.join(project_dir, "requirements.txt")
        if not os.path.isfile(req):
            _emit("e", "[!] requirements.txt not found")
            return
        libs = os.path.join(project_dir, ".pylibs")
        os.makedirs(libs, exist_ok=True)
        if libs not in sys.path:
            sys.path.insert(0, libs)
        seen = set()
        good = bad = 0
        with open(req, encoding="utf-8", errors="replace") as f:
            for raw in f:
                line = raw.split("#")[0].strip()
                if not line or line.startswith("-"):
                    continue
                name, ver = _parse_req(line)
                if not name:
                    continue
                if _install_one(name, ver, libs, seen):
                    good += 1
                else:
                    bad += 1
        _emit("i", "[+] Done: %d ok, %d skipped/failed" % (good, bad))
        if bad:
            _emit("e", "[!] Skipped packages need native code. Add them in app/build.gradle.kts -> pip { install(...) } if Chaquopy supports them.")
    except BaseException:
        _emit("e", traceback.format_exc().rstrip())
    finally:
        _end(running)
