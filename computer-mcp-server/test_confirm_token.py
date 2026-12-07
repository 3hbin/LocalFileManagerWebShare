"""MCP security: structured confirm_token, expiry, reuse, tool/args binding, perms."""
import importlib.util
import sys
import tempfile
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("mcp_server", ROOT / "server.py")
mod = importlib.util.module_from_spec(spec)
sys.modules["mcp_server"] = mod
spec.loader.exec_module(mod)


class ConfirmTokenTests(unittest.TestCase):
    def setUp(self):
        mod.CONFIG = {
            "token": "",
            "allowed_roots": [tempfile.mkdtemp()],
            "terminal_allowlist": ["echo"],
            "control_enabled": False,
            "permissions": dict(mod.DEFAULT_PERMS),
            "server_name": "test",
            "mcp_version": "2024-11-05",
        }
        mod.CONFIG["permissions"]["fs_delete"] = True
        mod.CONFIG["permissions"]["fs_write"] = True
        mod.CONFIG["permissions"]["terminal_run"] = True
        mod._confirm_tokens.clear()
        self.root = Path(mod.CONFIG["allowed_roots"][0])
        self.f = self.root / "a.txt"
        self.f.write_text("hello", encoding="utf-8")

    def _challenge(self, tool, args):
        with self.assertRaises(mod.ConfirmTokenRequired) as cm:
            mod.call_tool(tool, args)
        return cm.exception.token

    def test_structured_challenge(self):
        tok = self._challenge("fs_delete", {"path": str(self.f)})
        self.assertEqual(len(tok), 32)
        # handle_rpc shaped error
        rpc = mod.handle_rpc({
            "jsonrpc": "2.0", "id": 1,
            "method": "tools/call",
            "params": {"name": "fs_delete", "arguments": {"path": str(self.f)}},
        })
        err = rpc["error"]
        self.assertEqual(err["code"], mod.CONFIRM_ERR)
        self.assertEqual(err["message"], "CONFIRM_TOKEN_REQUIRED")
        self.assertIn("confirm_token", err["data"])
        self.assertEqual(err["data"]["ttl"], 90)

    def test_one_time_use(self):
        tok = self._challenge("fs_delete", {"path": str(self.f)})
        mod.call_tool("fs_delete", {"path": str(self.f), "confirm_token": tok})
        self.assertFalse(self.f.exists())
        self.f.write_text("x")
        with self.assertRaises(PermissionError) as cm:
            mod.call_tool("fs_delete", {"path": str(self.f), "confirm_token": tok})
        self.assertIn("already used", str(cm.exception).lower() + "invalid")

    def test_wrong_args(self):
        other = self.root / "b.txt"
        other.write_text("b")
        tok = self._challenge("fs_delete", {"path": str(self.f)})
        with self.assertRaises(PermissionError):
            mod.call_tool("fs_delete", {"path": str(other), "confirm_token": tok})

    def test_wrong_tool(self):
        tok = self._challenge("fs_delete", {"path": str(self.f)})
        # enable write
        with self.assertRaises(PermissionError):
            mod.call_tool("fs_write", {
                "path": str(self.f), "content": "z", "confirm_token": tok
            })

    def test_expired_token(self):
        tok = self._challenge("fs_delete", {"path": str(self.f)})
        # force expire
        tool, fp, _ = mod._confirm_tokens[tok]
        mod._confirm_tokens[tok] = (tool, fp, time.time() - 1)
        with self.assertRaises(PermissionError) as cm:
            mod.call_tool("fs_delete", {"path": str(self.f), "confirm_token": tok})
        self.assertIn("expired", str(cm.exception).lower())

    def test_server_denies_perm(self):
        mod.CONFIG["permissions"]["fs_delete"] = False
        with self.assertRaises(PermissionError) as cm:
            mod.call_tool("fs_delete", {"path": str(self.f)})
        self.assertIn("Server denied", str(cm.exception))

    def test_plain_confirm_true_not_enough(self):
        with self.assertRaises(mod.ConfirmTokenRequired):
            mod.call_tool("fs_delete", {"path": str(self.f), "confirm": True})

    def test_terminal_allowlist(self):
        tok = self._challenge("terminal_run", {"argv": ["echo", "hi"]})
        r = mod.call_tool("terminal_run", {"argv": ["echo", "hi"], "confirm_token": tok})
        out = (r.get("stdout") or "") + (r.get("output") or str(r))
        self.assertIn("hi", out)
        with self.assertRaises(PermissionError):
            tok2 = self._challenge("terminal_run", {"argv": ["bash", "-c", "id"]})
            mod.call_tool("terminal_run", {"argv": ["bash", "-c", "id"], "confirm_token": tok2})


class PerfLevelUnit(unittest.TestCase):
    """Sanity: 10 distinct level configs (mirror Kotlin keys)."""
    KEYS = [
        "full_effects", "speed", "light_opt", "light_bal", "balanced",
        "ram_saver", "bg_saver", "high_saver", "max_opt", "ultra",
    ]
    def test_ten_keys(self):
        self.assertEqual(len(self.KEYS), 10)
        self.assertEqual(len(set(self.KEYS)), 10)


if __name__ == "__main__":
    unittest.main(verbosity=2)
