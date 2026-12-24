"""Unit tests for APK toolkit helpers (zip-level, no Android PM)."""
import hashlib
import tempfile
import unittest
import zipfile
from pathlib import Path


def sha256(p: Path) -> str:
    h = hashlib.sha256()
    h.update(p.read_bytes())
    return h.hexdigest()


def entry_digests(apk: Path):
    out = {}
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            if info.is_dir():
                continue
            data = z.read(info.filename)
            out[info.filename] = hashlib.sha256(data).hexdigest()
    return out


def extract_safe(apk: Path, dest: Path) -> int:
    n = 0
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            target = (dest / info.filename).resolve()
            if not str(target).startswith(str(dest.resolve())):
                raise SecurityError(f"escape {info.filename}")
            if info.is_dir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(z.read(info.filename))
                n += 1
    return n


class SecurityError(Exception):
    pass


class ApkToolkitTests(unittest.TestCase):
    def setUp(self):
        self.td = Path(tempfile.mkdtemp())
        self.apk = self.td / "sample.apk"
        with zipfile.ZipFile(self.apk, "w") as z:
            z.writestr("AndroidManifest.xml", b"\x00\x00tiny")
            z.writestr("classes.dex", b"dex\n035\x00" + b"\x00" * 100)
            z.writestr("res/values/strings.xml", b"<resources></resources>")

    def test_extract_count(self):
        dest = self.td / "out"
        n = extract_safe(self.apk, dest)
        self.assertEqual(n, 3)
        self.assertTrue((dest / "classes.dex").is_file())

    def test_path_traversal_blocked(self):
        evil = self.td / "evil.apk"
        with zipfile.ZipFile(evil, "w") as z:
            z.writestr("../escape.txt", b"x")
        dest = self.td / "safe"
        dest.mkdir()
        with self.assertRaises(SecurityError):
            extract_safe(evil, dest)

    def test_compare_changed(self):
        b = self.td / "b.apk"
        with zipfile.ZipFile(b, "w") as z:
            z.writestr("AndroidManifest.xml", b"\x00\x00tiny")
            z.writestr("classes.dex", b"dex\n035\x00" + b"\xff" * 100)
            z.writestr("res/values/strings.xml", b"<resources></resources>")
        da, db = entry_digests(self.apk), entry_digests(b)
        changed = [k for k in da if k in db and da[k] != db[k]]
        self.assertIn("classes.dex", changed)
        self.assertNotEqual(sha256(self.apk), sha256(b))

    def test_dex_magic(self):
        with zipfile.ZipFile(self.apk) as z:
            data = z.read("classes.dex")
        self.assertTrue(data.startswith(b"dex"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
