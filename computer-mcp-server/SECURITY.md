# Computer MCP security

- confirm_token one-time + structured JSON-RPC error code -32001
- server-side permissions map
- default bind 127.0.0.1; non-loopback requires token >= 16
- Discovery: UDP 39200 + optional mDNS `_lfm-mcp._tcp` (pip install zeroconf)
- HTTPS: terminate TLS at Caddy/Nginx reverse proxy to localhost:8765; do not disable auth
