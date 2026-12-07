#!/usr/bin/env python3
"""
Computer MCP Server for LocalFileManagerWebShare (Android client).

Protocol: JSON-RPC 2.0 over HTTP POST /mcp  (MCP-compatible tools/list + tools/call)
Auth: optional Bearer token (Authorization header or X-MCP-Token)
Discovery: UDP reply on port 39200 for LAN probe "LFM_MCP_PROBE"

Security defaults:
- Only paths under ALLOWED_ROOTS
- Terminal commands must match allowlist (no shell interpolation)
- Computer control tools require CONTROL_ENABLED=1 and are off by default

Windows / Linux / macOS: python3 server.py
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import socket
import socketserver
import subprocess
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple
from urllib.parse import urlparse

DEFAULT_PORT = 8765
DISCOVERY_PORT = 39200
MAX_READ = 512 * 1024
MAX_OUTPUT = 64 * 1024
CMD_TIMEOUT = 30
RATE_WINDOW = 1.0
RATE_MAX = 30
_rate = {}  # ip -> [timestamps]
_confirm_tokens = {}  # token -> (tool, fingerprint, expires)
CONFIRM_TTL = 90.0
CONFIRM_ERR = -32001

DEFAULT_PERMS = {
    "fs_list": True, "fs_search": True, "fs_stat": True, "fs_read": True,
    "fs_mkdir": False, "fs_rename": False, "fs_copy": False,
    "fs_write": False, "fs_delete": False,
    "terminal_run": False, "server_info": True,
    "screen_info": False, "screen_capture": False,
    "input_mouse": False, "input_key": False,
}
SENSITIVE_TOOLS = {"fs_write", "fs_delete", "terminal_run", "fs_rename", "fs_copy", "fs_mkdir"}

def _fingerprint(tool: str, args: dict) -> str:
    base = {k: v for k, v in args.items() if k not in ("confirm", "confirm_token")}
    blob = json.dumps({"t": tool, "a": base}, sort_keys=True, ensure_ascii=False, default=str)
    return hashlib.sha256(blob.encode()).hexdigest()

def issue_confirm_token(tool: str, args: dict) -> str:
    base = {k: v for k, v in args.items() if k not in ("confirm", "confirm_token")}
    tok = hashlib.sha256(f"{time.time()}:{tool}:{os.urandom(16).hex()}".encode()).hexdigest()[:32]
    _confirm_tokens[tok] = (tool, _fingerprint(tool, base), time.time() + CONFIRM_TTL)
    now = time.time()
    for k in [k for k, v in _confirm_tokens.items() if v[2] < now]:
        _confirm_tokens.pop(k, None)
    return tok

class ConfirmTokenRequired(Exception):
    def __init__(self, tool: str, token: str):
        self.tool = tool
        self.token = token
        super().__init__("CONFIRM_TOKEN_REQUIRED")

def verify_confirm_token(tool: str, args: dict) -> None:
    token = str(args.get("confirm_token") or "").strip()
    if not token:
        new_tok = issue_confirm_token(tool, args)
        raise ConfirmTokenRequired(tool, new_tok)
    entry = _confirm_tokens.pop(token, None)
    if entry is None:
        raise PermissionError("confirm_token invalid or already used")
    exp_tool, fp, exp = entry
    if exp < time.time():
        raise PermissionError("confirm_token expired")
    if exp_tool != tool:
        raise PermissionError("confirm_token tool mismatch")
    base = {k: v for k, v in args.items() if k not in ("confirm", "confirm_token")}
    if fp != _fingerprint(tool, base):
        raise PermissionError("confirm_token does not match this request")

def server_allows(tool: str) -> bool:
    perms = CONFIG.get("permissions") or {}
    if tool in perms:
        return bool(perms[tool])
    return bool(DEFAULT_PERMS.get(tool, False))


# -------------------- config --------------------

def load_config(path: Path) -> dict:
    if path.exists():
        with path.open("r", encoding="utf-8") as f:
            return json.load(f)
    cfg = {
        "token": "",  # empty = no auth (LAN only recommended)
        "allowed_roots": [str(Path.home())],
        "terminal_allowlist": ["python", "python3", "node", "npm", "git", "dir", "ls", "pwd", "echo", "type", "cat", "where", "which"],
        "control_enabled": False,
        "permissions": dict(DEFAULT_PERMS),
        "server_name": socket.gethostname(),
        "mcp_version": "2024-11-05",
    }
    path.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
    return cfg


CONFIG: dict = {}


def under_allowed(path: str) -> Path:
    p = Path(path).expanduser().resolve()
    roots = [Path(r).expanduser().resolve() for r in CONFIG.get("allowed_roots", [])]
    for root in roots:
        try:
            p.relative_to(root)
            return p
        except ValueError:
            continue
    raise PermissionError(f"Path not under allowed roots: {p}")


def rate_ok(ip: str) -> bool:
    now = time.time()
    q = _rate.setdefault(ip, [])
    while q and now - q[0] > RATE_WINDOW:
        q.pop(0)
    if len(q) >= RATE_MAX:
        return False
    q.append(now)
    return True


def check_token(handler: BaseHTTPRequestHandler) -> bool:
    expected = (CONFIG.get("token") or "").strip()
    require = bool(CONFIG.get("require_token", False))
    if not expected:
        return not require
    auth = handler.headers.get("Authorization", "")
    token = handler.headers.get("X-MCP-Token", "")
    if auth.lower().startswith("bearer "):
        token = auth[7:].strip()
    # constant-time compare
    a = hashlib.sha256(token.encode()).digest()
    b = hashlib.sha256(expected.encode()).digest()
    return a == b


# -------------------- tools --------------------

def tool_defs() -> List[dict]:
    tools = [
        {
            "name": "fs_list",
            "description": "List directory entries under allowed roots",
            "inputSchema": {
                "type": "object",
                "properties": {"path": {"type": "string"}, "limit": {"type": "integer"}},
                "required": ["path"],
            },
        },
        {
            "name": "fs_search",
            "description": "Search files by name substring",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "query": {"type": "string"},
                    "limit": {"type": "integer"},
                },
                "required": ["path", "query"],
            },
        },
        {
            "name": "fs_stat",
            "description": "File metadata",
            "inputSchema": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": ["path"],
            },
        },
        {
            "name": "fs_read",
            "description": "Read file text (chunked, max size enforced)",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "offset": {"type": "integer"},
                    "length": {"type": "integer"},
                },
                "required": ["path"],
            },
        },
        {
            "name": "fs_mkdir",
            "description": "Create directory",
            "inputSchema": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": ["path"],
            },
        },
        {
            "name": "fs_rename",
            "description": "Rename or move within allowed roots",
            "inputSchema": {
                "type": "object",
                "properties": {"src": {"type": "string"}, "dst": {"type": "string"}},
                "required": ["src", "dst"],
            },
        },
        {
            "name": "fs_copy",
            "description": "Copy file within allowed roots",
            "inputSchema": {
                "type": "object",
                "properties": {"src": {"type": "string"}, "dst": {"type": "string"}},
                "required": ["src", "dst"],
            },
        },
        {
            "name": "fs_delete",
            "description": "Delete file or empty dir (requires confirm=true)",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "confirm": {"type": "boolean"},
                },
                "required": ["path", "confirm"],
            },
        },
        {
            "name": "fs_write",
            "description": "Write text file (backup .bak if exists). confirm=true required.",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "content": {"type": "string"},
                    "confirm": {"type": "boolean"},
                },
                "required": ["path", "content", "confirm"],
            },
        },
        {
            "name": "terminal_run",
            "description": "Run allowlisted command with argv list (no shell)",
            "inputSchema": {
                "type": "object",
                "properties": {
                    "argv": {"type": "array", "items": {"type": "string"}},
                    "cwd": {"type": "string"},
                    "confirm": {"type": "boolean"},
                },
                "required": ["argv", "confirm"],
            },
        },
        {
            "name": "server_info",
            "description": "Server name, roots, capabilities",
            "inputSchema": {"type": "object", "properties": {}},
        },
    ]
    if CONFIG.get("control_enabled"):
        tools.append(
            {
                "name": "screen_info",
                "description": "Basic screen size if supported (optional dependency)",
                "inputSchema": {"type": "object", "properties": {}},
            }
        )
    return tools


def call_tool(name: str, arguments: dict) -> Any:
    if not server_allows(name):
        raise PermissionError(f"Server denied tool: {name}")
    if name in SENSITIVE_TOOLS:
        verify_confirm_token(name, arguments)
    if name == "server_info":
        return {
            "name": CONFIG.get("server_name"),
            "mcp_version": CONFIG.get("mcp_version"),
            "allowed_roots": CONFIG.get("allowed_roots"),
            "terminal_allowlist": CONFIG.get("terminal_allowlist"),
            "control_enabled": bool(CONFIG.get("control_enabled")),
            "platform": sys.platform,
        }
    if name == "fs_list":
        p = under_allowed(arguments["path"])
        if not p.is_dir():
            raise FileNotFoundError("Not a directory")
        limit = int(arguments.get("limit") or 200)
        items = []
        for i, child in enumerate(sorted(p.iterdir(), key=lambda x: x.name.lower())):
            if i >= limit:
                break
            st = child.stat()
            items.append(
                {
                    "name": child.name,
                    "path": str(child),
                    "is_dir": child.is_dir(),
                    "size": st.st_size if child.is_file() else None,
                    "mtime": int(st.st_mtime),
                }
            )
        return {"items": items}
    if name == "fs_search":
        root = under_allowed(arguments["path"])
        q = (arguments.get("query") or "").lower()
        limit = int(arguments.get("limit") or 50)
        found = []
        for dirpath, dirnames, filenames in os.walk(root):
            # prevent walking out — os.walk stays under root
            for fn in filenames:
                if q in fn.lower():
                    fp = Path(dirpath) / fn
                    found.append(str(fp))
                    if len(found) >= limit:
                        return {"matches": found}
        return {"matches": found}
    if name == "fs_stat":
        p = under_allowed(arguments["path"])
        st = p.stat()
        return {
            "path": str(p),
            "is_dir": p.is_dir(),
            "size": st.st_size,
            "mtime": int(st.st_mtime),
        }
    if name == "fs_read":
        p = under_allowed(arguments["path"])
        if not p.is_file():
            raise FileNotFoundError("Not a file")
        offset = int(arguments.get("offset") or 0)
        length = min(int(arguments.get("length") or MAX_READ), MAX_READ)
        with p.open("rb") as f:
            f.seek(offset)
            data = f.read(length)
        try:
            text = data.decode("utf-8")
        except UnicodeDecodeError:
            text = data.decode("utf-8", errors="replace")
        return {"offset": offset, "length": len(data), "text": text, "truncated": len(data) == length}
    if name == "fs_mkdir":
        p = under_allowed(arguments["path"])
        p.mkdir(parents=True, exist_ok=True)
        return {"ok": True, "path": str(p)}
    if name == "fs_rename":
        src = under_allowed(arguments["src"])
        dst = under_allowed(arguments["dst"])
        src.rename(dst)
        return {"ok": True, "path": str(dst)}
    if name == "fs_copy":
        import shutil

        src = under_allowed(arguments["src"])
        dst = under_allowed(arguments["dst"])
        if src.is_dir():
            shutil.copytree(src, dst)
        else:
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)
        return {"ok": True, "path": str(dst)}
    if name == "fs_delete":
        # sensitive ops gated by verify_confirm_token at entry
        p = under_allowed(arguments["path"])
        if p.is_dir():
            p.rmdir()  # empty only
        else:
            p.unlink()
        return {"ok": True}
    if name == "fs_write":
        # sensitive ops gated by verify_confirm_token at entry
        p = under_allowed(arguments["path"])
        content = arguments.get("content") or ""
        if len(content.encode("utf-8")) > MAX_READ * 2:
            raise ValueError("content too large")
        if p.exists() and p.is_file():
            bak = Path(str(p) + ".bak")
            bak.write_bytes(p.read_bytes())
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
        return {"ok": True, "path": str(p)}
    if name == "terminal_run":
        # sensitive ops gated by verify_confirm_token at entry
        argv = arguments.get("argv") or []
        if not isinstance(argv, list) or not argv:
            raise ValueError("argv must be non-empty list")
        argv = [str(x) for x in argv]
        allow = set(CONFIG.get("terminal_allowlist") or [])
        if argv[0] not in allow and Path(argv[0]).name not in allow:
            raise PermissionError(f"Command not allowlisted: {argv[0]}")
        cwd = arguments.get("cwd")
        if cwd:
            cwd_path = under_allowed(cwd)
        else:
            cwd_path = Path(CONFIG["allowed_roots"][0]).expanduser()
        proc = subprocess.run(
            argv,
            cwd=str(cwd_path),
            capture_output=True,
            timeout=CMD_TIMEOUT,
            shell=False,
        )
        out = (proc.stdout or b"")[:MAX_OUTPUT]
        err = (proc.stderr or b"")[:MAX_OUTPUT]
        return {
            "code": proc.returncode,
            "stdout": out.decode("utf-8", errors="replace"),
            "stderr": err.decode("utf-8", errors="replace"),
        }
    if name == "screen_info":
        if not CONFIG.get("control_enabled"):
            raise PermissionError("control disabled")
        try:
            import tkinter as tk

            r = tk.Tk()
            w, h = r.winfo_screenwidth(), r.winfo_screenheight()
            r.destroy()
            return {"width": w, "height": h}
        except Exception as e:
            return {"error": str(e), "hint": "Install OS-specific control libs separately"}
    raise ValueError(f"Unknown tool: {name}")


def handle_rpc(msg: dict) -> dict:
    mid = msg.get("id")
    method = msg.get("method")
    params = msg.get("params") or {}
    try:
        if method == "initialize":
            result = {
                "protocolVersion": CONFIG.get("mcp_version", "2024-11-05"),
                "serverInfo": {"name": "localfm-computer-mcp", "version": "1.0.0"},
                "capabilities": {"tools": {}},
            }
        elif method == "ping" or method == "notifications/initialized":
            result = {}
        elif method == "tools/list":
            result = {"tools": tool_defs()}
        elif method == "tools/call":
            name = params.get("name")
            args = params.get("arguments") or {}
            result = {
                "content": [{"type": "text", "text": json.dumps(call_tool(name, args), ensure_ascii=False)}],
                "isError": False,
            }
        else:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"Method not found: {method}"}}
        return {"jsonrpc": "2.0", "id": mid, "result": result}
    except ConfirmTokenRequired as e:
        return {
            "jsonrpc": "2.0",
            "id": mid,
            "error": {
                "code": CONFIRM_ERR,
                "message": "CONFIRM_TOKEN_REQUIRED",
                "data": {
                    "confirm_token": e.token,
                    "ttl": int(CONFIRM_TTL),
                    "tool": e.tool,
                },
            },
        }
    except Exception as e:
        return {
            "jsonrpc": "2.0",
            "id": mid,
            "error": {
                "code": -32000,
                "message": str(e),
                "data": {"type": type(e).__name__},
            },
        }


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        # never log Authorization headers
        sys.stderr.write("MCP %s - %s\n" % (self.address_string(), fmt % args))

    def _send(self, code: int, body: bytes, content_type: str = "application/json"):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization, X-MCP-Token")
        self.send_header("Access-Control-Allow-Methods", "POST, GET, OPTIONS")
        self.end_headers()

    def do_GET(self):
        if self.path in ("/", "/health"):
            body = json.dumps(
                {
                    "ok": True,
                    "name": CONFIG.get("server_name"),
                    "mcp": True,
                    "version": CONFIG.get("mcp_version"),
                }
            ).encode()
            self._send(200, body)
            return
        self._send(404, b'{"error":"not found"}')

    def do_POST(self):
        if self.path not in ("/mcp", "/"):
            self._send(404, b'{"error":"not found"}')
            return
        ip = self.client_address[0]
        if not rate_ok(ip):
            self._send(429, b'{"error":"rate limit"}')
            return
        if not check_token(self):
            self._send(401, b'{"error":"unauthorized"}')
            return
        n = int(self.headers.get("Content-Length") or 0)
        if n > 2_000_000:
            self._send(413, b'{"error":"body too large"}')
            return
        raw = self.rfile.read(n)
        try:
            msg = json.loads(raw.decode("utf-8"))
        except Exception:
            self._send(400, b'{"error":"invalid json"}')
            return
        if isinstance(msg, list):
            resp = [handle_rpc(m) for m in msg]
        else:
            resp = handle_rpc(msg)
        self._send(200, json.dumps(resp).encode("utf-8"))


def discovery_loop(http_port: int, stop: threading.Event):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.bind(("", DISCOVERY_PORT))
    except OSError as e:
        sys.stderr.write(f"Discovery bind failed: {e}\n")
        return
    sock.settimeout(1.0)
    while not stop.is_set():
        try:
            data, addr = sock.recvfrom(256)
        except socket.timeout:
            continue
        except OSError:
            break
        if data.decode("utf-8", errors="ignore").strip() == "LFM_MCP_PROBE":
            payload = json.dumps(
                {
                    "name": CONFIG.get("server_name"),
                    "port": http_port,
                    "mcp": True,
                    "version": CONFIG.get("mcp_version"),
                }
            ).encode()
            sock.sendto(payload, addr)
    sock.close()



def mdns_publish(http_port: int, stop: threading.Event):
    """Optional DNS-SD publish via zeroconf. Falls back silently if not installed."""
    try:
        from zeroconf import ServiceInfo, Zeroconf
        import socket as _socket
    except Exception as e:
        print("mDNS: zeroconf not installed (%s). pip install zeroconf" % e)
        return
    try:
        hostname = CONFIG.get("server_name") or _socket.gethostname()
        # Get a non-loopback IPv4 if possible
        ip = "127.0.0.1"
        try:
            for info in _socket.getaddrinfo(hostname, None, _socket.AF_INET):
                cand = info[4][0]
                if not cand.startswith("127."):
                    ip = cand
                    break
        except Exception:
            pass
        desc = {"path": "/mcp", "version": str(CONFIG.get("mcp_version", ""))}
        service = ServiceInfo(
            "_lfm-mcp._tcp.local.",
            "%s._lfm-mcp._tcp.local." % hostname,
            addresses=[_socket.inet_aton(ip)],
            port=http_port,
            properties=desc,
            server="%s.local." % hostname,
        )
        zc = Zeroconf()
        zc.register_service(service)
        print("mDNS: published _lfm-mcp._tcp on %s:%s" % (ip, http_port))
        while not stop.is_set():
            time.sleep(0.5)
        zc.unregister_service(service)
        zc.close()
    except Exception as e:
        print("mDNS publish failed:", e)


def main():
    global CONFIG
    ap = argparse.ArgumentParser(description="LocalFM Computer MCP Server")
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=DEFAULT_PORT)
    ap.add_argument("--config", default="mcp_config.json")
    args = ap.parse_args()
    CONFIG = load_config(Path(args.config))
    host = args.host.strip()
    loopback = host in ("127.0.0.1", "::1", "localhost")
    tok = (CONFIG.get("token") or "").strip()
    if not loopback:
        CONFIG["require_token"] = True
        if len(tok) < 16:
            raise SystemExit(
                "Refusing non-loopback bind without strong token "
                "(token >= 16 chars in mcp_config.json, or --host 127.0.0.1)."
            )
    stop = threading.Event()
    t = threading.Thread(target=discovery_loop, args=(args.port, stop), daemon=True)
    t.start()
    threading.Thread(target=mdns_publish, args=(args.port, stop), daemon=True).start()
    httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"Computer MCP listening on http://{args.host}:{args.port}/mcp")
    print(f"Health: http://127.0.0.1:{args.port}/health")
    print(f"Discovery UDP :{DISCOVERY_PORT}  config={args.config}")
    print("Default permission model: allowlist terminal, path jail, control off.")
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        stop.set()
        httpd.shutdown()


if __name__ == "__main__":
    main()
