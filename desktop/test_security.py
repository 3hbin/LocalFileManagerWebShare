"""
Kiểm thử bảo mật và hành vi khớp LocalWebServer.kt:
- Parse cookie chính xác (không dùng contains).
- Path traversal reject.
- Sanitize tên tệp Unicode / path.
- Receive-only chặn tải /s/, download, zip, API ghi.
- Temp-link one-time (mô phỏng race đơn giản).
- Upload multi field names.
"""
from __future__ import annotations

import concurrent.futures
import email.parser
import email.policy
import http.server
import json
import os
import secrets
import tempfile
import threading
import unittest
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar


# --- Mirror logic from LocalWebServer.kt (cookieValue) ---

def cookie_value(header: str, name: str) -> str | None:
    if not header or not header.strip():
        return None
    for part in header.split(";"):
        piece = part.strip()
        if not piece:
            continue
        eq = piece.find("=")
        if eq <= 0:
            continue
        key = piece[:eq].strip()
        if key == name:
            return piece[eq + 1 :].strip()
    return None


def authorized(cookie_header: str, expected_token: str, password_blank: bool = False) -> bool:
    if password_blank or not expected_token:
        return True
    return cookie_value(cookie_header, "lfm") == expected_token


def resolve_safe_components(rel: str) -> bool:
    """True nếu path tương đối bị từ chối (giống resolveSafe reject)."""
    decoded = urllib.parse.unquote(rel).strip().lstrip("/")
    parts = [p for p in decoded.replace("\\", "/").split("/") if p != ""]
    return any(p in (".", "..") for p in parts)


def sanitize_file_name(raw: str) -> str:
    base = raw.replace("\\", "/").split("/")[-1].strip()
    out = []
    for ch in base:
        code = ord(ch)
        if code < 32 or code == 127:
            out.append("_")
        elif ch in '/\\:*?"<>|\0':
            out.append("_")
        else:
            out.append(ch)
    cleaned = "".join(out).strip().lstrip(".")
    return (cleaned[:200] if cleaned else "upload.bin")


TOKEN = secrets.token_hex(10)


class CookieAuthTests(unittest.TestCase):
    def test_exact_lfm_cookie(self):
        self.assertTrue(authorized(f"lfm={TOKEN}", TOKEN))

    def test_multiple_cookies_with_lfm(self):
        self.assertTrue(authorized(f"session=abc; lfm={TOKEN}; other=1", TOKEN))

    def test_wrong_token_rejected(self):
        self.assertFalse(authorized(f"lfm={TOKEN}X", TOKEN))
        self.assertFalse(authorized(f"lfm=prefix{TOKEN}", TOKEN))

    def test_substring_forgery_rejected(self):
        # contains("lfm=token") cũ sẽ chấp nhận; parse đúng thì từ chối
        self.assertFalse(authorized(f"xlfm={TOKEN}", TOKEN))
        self.assertFalse(authorized(f"lfm_extra={TOKEN}", TOKEN))
        self.assertFalse(authorized(f"notlfm={TOKEN}", TOKEN))
        self.assertFalse(authorized(f"lfm={TOKEN}extra", TOKEN))

    def test_empty_and_missing(self):
        self.assertFalse(authorized("", TOKEN))
        self.assertFalse(authorized("session=1", TOKEN))
        self.assertTrue(authorized("", TOKEN, password_blank=True))

    def test_cookie_value_spaces(self):
        self.assertEqual(cookie_value(f"  lfm={TOKEN}  ", "lfm"), TOKEN)


class PathSanitizeTests(unittest.TestCase):
    def test_traversal_rejected(self):
        self.assertTrue(resolve_safe_components("../etc/passwd"))
        self.assertTrue(resolve_safe_components("foo/../../etc"))
        self.assertTrue(resolve_safe_components("a/./b"))
        self.assertTrue(resolve_safe_components("%2e%2e/secret"))

    def test_normal_paths_ok(self):
        self.assertFalse(resolve_safe_components("docs/file.txt"))
        self.assertFalse(resolve_safe_components("ảnh/hình.png"))
        self.assertFalse(resolve_safe_components("file..name.txt"))  # tên có ".." nhưng không phải component

    def test_unicode_filename(self):
        self.assertEqual(sanitize_file_name("Báo cáo quý 1.pdf"), "Báo cáo quý 1.pdf")
        self.assertEqual(sanitize_file_name("写真.jpg"), "写真.jpg")

    def test_path_in_name_stripped(self):
        self.assertEqual(sanitize_file_name("../../etc/passwd"), "passwd")
        self.assertEqual(sanitize_file_name("C:\\Windows\\a.txt"), "a.txt")

    def test_dangerous_chars(self):
        self.assertNotIn("/", sanitize_file_name("a/b:c*d?.txt"))


PASSWORD = "secret-pass"
# token mirror: not real SHA, FakeShare uses fixed TOKEN


class FakeShareRO(http.server.BaseHTTPRequestHandler):
    """Máy chủ giả hỗ trợ receiveOnly + /s/ + cookie parse đúng."""

    root = None
    password = PASSWORD
    receive_only = False
    token = TOKEN
    temp_links: dict = {}

    def log_message(self, *args):
        pass

    def _cookie_ok(self) -> bool:
        if not self.password:
            return True
        raw = self.headers.get("Cookie", "")
        return cookie_value(raw, "lfm") == self.token

    def _send(self, code, body=b"", ctype="text/plain", extra=None):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        qs = urllib.parse.parse_qs(parsed.query)

        if path.startswith("/s/"):
            if self.receive_only:
                return self._send(403, "Chế độ chỉ nhận tệp: không cho phép tải qua liên kết tạm")
            tok = path[len("/s/") :]
            link = self.temp_links.get(tok)
            if not link or link["uses"] <= 0:
                return self._send(404, "expired")
            link["uses"] -= 1
            data = open(link["file"], "rb").read()
            return self._send(200, data, "application/octet-stream")

        if not self._cookie_ok() and self.password:
            return self._send(401, "<html>login</html>", "text/html")

        if self.receive_only:
            if path in ("/", "/browse") or path.startswith("/browse"):
                return self._send(200, "<html>upload only</html>", "text/html")
            if path == "/api/list":
                return self._send(200, json.dumps({"path": "", "items": []}), "application/json")
            return self._send(403, "Chế độ chỉ nhận tệp")

        if path == "/download":
            rel = qs.get("p", [""])[0]
            if resolve_safe_components(rel):
                return self._send(404, "not found")
            fp = os.path.join(self.root, rel)
            if not os.path.isfile(fp):
                return self._send(404, "not found")
            return self._send(200, open(fp, "rb").read(), "application/octet-stream")

        if path == "/api/list":
            return self._send(200, json.dumps({"path": "", "items": []}), "application/json")

        return self._send(404, "not found")

    def do_POST(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length) if length else b""

        if path == "/login":
            form = {k: v[0] for k, v in urllib.parse.parse_qs(body.decode("utf-8")).items()}
            if form.get("password") != self.password:
                return self._send(401, "bad")
            return self._send(200, "ok", extra={"Set-Cookie": f"lfm={self.token}; Path=/; HttpOnly"})

        if not self._cookie_ok() and self.password:
            return self._send(401, "login")

        if self.receive_only and path != "/upload":
            return self._send(403, "receive_only")

        if path == "/upload":
            # Parse multipart loosely: count parts named file_*
            ctype = self.headers.get("Content-Type", "")
            if "multipart/form-data" not in ctype:
                return self._send(400, "need multipart")
            msg = email.parser.BytesParser(policy=email.policy.default).parsebytes(
                b"Content-Type: " + ctype.encode() + b"\r\n\r\n" + body
            )
            saved = []
            for part in msg.iter_parts():
                name = part.get_param("name", header="content-disposition")
                filename = part.get_filename()
                if not name:
                    continue
                if name == "file" or name.startswith("file_") or name.startswith("file"):
                    if filename:
                        data = part.get_payload(decode=True) or b""
                        safe = sanitize_file_name(filename)
                        dest = os.path.join(self.root, safe)
                        base, ext = os.path.splitext(dest)
                        n = 1
                        while os.path.exists(dest):
                            dest = f"{base}_{n}{ext}"
                            n += 1
                        with open(dest, "wb") as f:
                            f.write(data)
                        saved.append(os.path.basename(dest))
            if not saved:
                return self._send(200, "Không nhận được tệp tải lên.")
            return self._send(200, f"Đã tải lên {len(saved)} tệp: {', '.join(saved)}")

        if path in ("/api/delete", "/api/rename", "/api/mkdir"):
            return self._send(200, json.dumps({"ok": True}), "application/json")

        return self._send(404, "not found")


def start_fake(receive_only=False, password=PASSWORD):
    root = tempfile.mkdtemp()
    FakeShareRO.root = root
    FakeShareRO.password = password
    FakeShareRO.receive_only = receive_only
    FakeShareRO.token = TOKEN
    FakeShareRO.temp_links = {}
    # seed a file + temp link
    sample = os.path.join(root, "secret.txt")
    with open(sample, "w", encoding="utf-8") as f:
        f.write("classified")
    FakeShareRO.temp_links["onetoken"] = {"file": sample, "uses": 1}

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), FakeShareRO)
    port = server.server_address[1]
    t = threading.Thread(target=server.serve_forever, daemon=True)
    t.start()
    return server, root, port


class ReceiveOnlyTests(unittest.TestCase):
    def setUp(self):
        self.server, self.root, self.port = start_fake(receive_only=True, password="")
        self.base = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.server.shutdown()

    def test_s_link_blocked(self):
        try:
            urllib.request.urlopen(f"{self.base}/s/onetoken")
            self.fail("expected 403")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 403)
            body = e.read().decode()
            self.assertIn("chỉ nhận", body)

    def test_download_blocked(self):
        try:
            urllib.request.urlopen(f"{self.base}/download?p=secret.txt")
            self.fail("expected 403")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 403)

    def test_upload_allowed(self):
        boundary = "----bound123"
        body = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="dir"\r\n\r\n\r\n'
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file_0"; filename="hello.txt"\r\n'
            f"Content-Type: text/plain\r\n\r\n"
            f"hi\r\n"
            f"--{boundary}--\r\n"
        ).encode()
        req = urllib.request.Request(
            f"{self.base}/upload",
            data=body,
            method="POST",
            headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
        )
        with urllib.request.urlopen(req) as r:
            text = r.read().decode()
            self.assertIn("Đã tải lên", text)
        self.assertTrue(os.path.isfile(os.path.join(self.root, "hello.txt")))

    def test_api_delete_blocked(self):
        req = urllib.request.Request(
            f"{self.base}/api/delete",
            data=b"p=secret.txt",
            method="POST",
            headers={"Content-Type": "application/x-www-form-urlencoded"},
        )
        try:
            urllib.request.urlopen(req)
            self.fail("expected 403")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 403)


class MultiUploadTests(unittest.TestCase):
    def setUp(self):
        self.server, self.root, self.port = start_fake(receive_only=False, password="")
        self.base = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.server.shutdown()

    def test_multi_file_upload_unique_keys(self):
        boundary = "----bound456"
        parts = []
        names = ["một.txt", "hai.txt", "ba.txt"]
        for i, name in enumerate(names):
            parts.append(
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="file_{i}"; filename="{name}"\r\n'
                f"Content-Type: text/plain\r\n\r\n"
                f"content-{i}\r\n"
            )
        parts.append(f"--{boundary}--\r\n")
        body = "".join(parts).encode("utf-8")
        req = urllib.request.Request(
            f"{self.base}/upload",
            data=body,
            method="POST",
            headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
        )
        with urllib.request.urlopen(req) as r:
            text = r.read().decode()
            self.assertIn("3 tệp", text)
        for n in names:
            self.assertTrue(os.path.isfile(os.path.join(self.root, n)), f"missing {n}")

    def test_duplicate_name_no_overwrite(self):
        for _ in range(2):
            boundary = "----bound789"
            body = (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="file_0"; filename="dup.txt"\r\n'
                f"Content-Type: text/plain\r\n\r\n"
                f"x\r\n"
                f"--{boundary}--\r\n"
            ).encode()
            req = urllib.request.Request(
                f"{self.base}/upload",
                data=body,
                method="POST",
                headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
            )
            with urllib.request.urlopen(req) as r:
                r.read()
        self.assertTrue(os.path.isfile(os.path.join(self.root, "dup.txt")))
        self.assertTrue(os.path.isfile(os.path.join(self.root, "dup_1.txt")))


class TempLinkOneTimeTests(unittest.TestCase):
    def setUp(self):
        self.server, self.root, self.port = start_fake(receive_only=False, password="")
        self.base = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.server.shutdown()

    def test_one_time_second_fails(self):
        with urllib.request.urlopen(f"{self.base}/s/onetoken") as r:
            self.assertEqual(r.read(), b"classified")
        try:
            urllib.request.urlopen(f"{self.base}/s/onetoken")
            self.fail("second use should 404")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 404)

    def test_concurrent_one_time_only_one_succeeds(self):
        # reset link uses to 1
        sample = os.path.join(self.root, "secret.txt")
        FakeShareRO.temp_links["race"] = {"file": sample, "uses": 1}
        results = []

        def hit():
            try:
                with urllib.request.urlopen(f"{self.base}/s/race") as r:
                    results.append(r.status)
            except urllib.error.HTTPError as e:
                results.append(e.code)

        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as ex:
            list(ex.map(lambda _: hit(), range(8)))
        self.assertEqual(results.count(200), 1)
        self.assertEqual(results.count(404), 7)


class CookieIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.server, self.root, self.port = start_fake(receive_only=False, password=PASSWORD)
        self.base = f"http://127.0.0.1:{self.port}"

    def tearDown(self):
        self.server.shutdown()

    def test_forged_substring_cookie_rejected(self):
        req = urllib.request.Request(
            f"{self.base}/api/list",
            headers={"Cookie": f"xlfm={TOKEN}"},
        )
        try:
            urllib.request.urlopen(req)
            self.fail("expected 401")
        except urllib.error.HTTPError as e:
            self.assertEqual(e.code, 401)

    def test_valid_cookie_accepted(self):
        req = urllib.request.Request(
            f"{self.base}/api/list",
            headers={"Cookie": f"session=1; lfm={TOKEN}"},
        )
        with urllib.request.urlopen(req) as r:
            self.assertEqual(r.status, 200)

    def test_login_sets_cookie(self):
        data = urllib.parse.urlencode({"password": PASSWORD}).encode()
        jar = CookieJar()
        opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
        req = urllib.request.Request(f"{self.base}/login", data=data, method="POST")
        with opener.open(req) as r:
            r.read()
        names = {c.name for c in jar}
        self.assertIn("lfm", names)


if __name__ == "__main__":
    unittest.main(verbosity=2)
