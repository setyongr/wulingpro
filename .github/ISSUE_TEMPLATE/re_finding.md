---
name: Clean-room reverse-engineering finding
about: Share a documented wire protocol, packet framing, or sensor/BLE finding toward vendor-free independence
title: "[RE Finding]: "
labels: roadmap
---

## Target Roadmap Phase
- [ ] Phase 1 — Clean-room QingLink Stream 0 / USB AOA / Wi-Fi P2P / TouchStream transport
- [ ] Phase 2 — Native Wuling Account / TSP / MQTT telemetry & IOV client
- [ ] Phase 3 — Native BLE digital key protocol
- [ ] Other component:

## Evidence Source & Clean-Room Hygiene
- **IMPORTANT:** Do NOT paste raw decompiled proprietary Java/Kotlin methods, proprietary binaries, APKs, VINs, tokens, MAC addresses, or private credentials.
- Describe **wire behavior, byte offsets, headers, message IDs, state transitions, and verified device observations** in your own words.

## Observed Protocol / State Machine Specification
```text
(Packet format, endpoints, UUIDs, constants, state transitions)
```

## Verification Notes
- What hardware/trace verified this (and any unverified unknowns)?
