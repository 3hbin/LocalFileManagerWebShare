# Unified patch notes

Base commit: 00164034914ed203cb39ee2a34b051dff56e44d5 (main)

## Included from phase 1–2
- NetworkUtils.isPrivateHost via InetAddress
- Performance 10 levels (PerfLevel)

## Included from phase 3–6 + final
- APK Toolkit: Info, Extract, AXML binary parser, DEX structure parser, Compare, Signature inspect (PM), Unsigned repack
- APK Toolkit UI + MainActivity menu
- RuntimeProbe with ProbeState enum
- Not included: full arsc editor, quick editor signed export, Debian rootfs, on-device apksigner, GUI control

## Tests run in this environment
- desktop/test_apk_toolkit.py: PASS
- assembleDebug: NOT RUN (no Android SDK here)