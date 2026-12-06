# Computer MCP Server (LocalFileManagerWebShare)

JSON-RPC 2.0 MCP-compatible tools server for the Android **Computer MCP** client.

## Requirements

- Python 3.9+
- Windows 10/11, Linux, or macOS

## Quick start (Windows)

```bat
cd computer-mcp-server
python server.py
```

First run creates `mcp_config.json`.

## Config (`mcp_config.json`)

| Field | Meaning |
|-------|---------|
| `token` | If non-empty, require `Authorization: Bearer <token>` or `X-MCP-Token` |
| `allowed_roots` | Path jail — tools cannot escape these folders |
| `terminal_allowlist` | Executable names allowed for `terminal_run` |
| `control_enabled` | Screen info only when true (default false) |
| `server_name` | Shown in LAN discovery |

## Android connection

1. Phone and PC on same Wi‑Fi (LAN).
2. Allow Python through Windows Firewall for private networks.
3. In app: **Computer MCP → Add server** → `http://<PC-LAN-IP>:8765/mcp`
4. Or **Scan LAN** (UDP probe port 39200).
5. Confirm server before connecting. Default client permissions: **read-only**.

## Internet

Do **not** expose this port raw on the public Internet. Use VPN (WireGuard/Tailscale) or an SSH tunnel, then point the app at the tunnel address with HTTPS/WSS terminator if you terminate TLS yourself.

## Safety

- No shell string interpolation for terminal tools
- Delete/write require `confirm: true`
- Empty-directory delete only for folders
- Writes create `.bak` when overwriting
