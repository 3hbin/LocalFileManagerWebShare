import json, os, tempfile, unittest
from pathlib import Path

# load server module functions by exec partial — import as script module
import importlib.util
spec = importlib.util.spec_from_file_location("mcp_server", Path(__file__).parent / "server.py")
# Avoid running main: import only by loading code with guard
import server as srv  # may fail if name conflict

class PathJail(unittest.TestCase):
    def test_under_allowed(self):
        with tempfile.TemporaryDirectory() as d:
            srv.CONFIG = {"allowed_roots": [d], "terminal_allowlist": ["echo"], "control_enabled": False, "server_name": "t", "mcp_version": "2024-11-05", "token": ""}
            ok = srv.under_allowed(os.path.join(d, "a.txt"))
            self.assertTrue(str(ok).startswith(d))
            with self.assertRaises(PermissionError):
                srv.under_allowed("/etc/passwd")

if __name__ == "__main__":
    unittest.main()
