# Unified patch notes

Base commit: 00164034914ed203cb39ee2a34b051dff56e44d5 (main)

## Included from phase 1–2
- MCP confirm_token structured JSON-RPC error (-32001 + data.confirm_token)
- Server-side permissions, sensitive tool gate, bind 127.0.0.1 default
- NetworkUtils.isPrivateHost via InetAddress
- Performance 10 levels (PerfLevel)

## Included from phase 3–6 + final
- APK Toolkit: Info, Extract, AXML binary parser, DEX structure parser, Compare, Signature inspect (PM), Unsigned repack
- APK Toolkit UI + MainActivity menu
- RuntimeProbe with ProbeState enum
- McpNsdDiscovery + optional zeroconf mDNS publish on server
- Not included: full arsc editor, quick editor signed export, Debian rootfs, on-device apksigner, GUI control

## Tests run in this environment
- desktop/test_apk_toolkit.py: PASS
- computer-mcp-server/test_confirm_token.py: PASS
- assembleDebug: NOT RUN (no Android SDK here)
