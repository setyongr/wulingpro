# Security Policy & Vehicle Safety

## Supported Code & Scope

Wuling Essentials is an independent open-source research and usability project (`GPL-3.0`) targeting PATEO/QingLink-equipped Wuling vehicles.

- Only the current `main` branch (`0.5.0+`) is maintained.
- Because `0.5.x` still relies on a user-supplied **My WULING+ 3.1.4** APK for vendor SDK features, note two known upstream limitations until our clean-room [Roadmap](ROADMAP.md) completes:
  1. Legacy Wuling login (`AccountClient.java`) communicates with Wuling's HTTPS endpoint using the original query-parameter protocol documented in [`docs/AUTHENTICATION.md`](docs/AUTHENTICATION.md). Wuling Essentials never persists or logs your password.
  2. Three retained vendor `.so` libraries remain 4 KiB `PT_LOAD` aligned (preventing 16 KiB ELF compliance until vendor SDK removal in Phase 4).

---

## Reporting a Vulnerability or Safety Issue

**Do NOT open a public GitHub issue** for:
- Vulnerabilities that weaken vehicle access control, BLE digital key security, authentication, or PIN/VIN verification
- Exposed credentials, signing keys, tokens, or unredacted user/vehicle identifiers in commits or documentation
- Bugs that could cause unintended vehicle actuation or unsafe driver distraction while moving

Instead, please report privately to the repository maintainer via GitHub **Private Vulnerability Reporting** (Security tab → *Report a vulnerability*) or direct maintainer contact if Private Vulnerability Reporting is enabled on your fork.

Please include:
- Affected file/component and steps to reproduce
- Potential impact (phone vs car head unit vs BLE/IOV)
- Any suggested remediation or patch

---

## Contributor Hygiene & Redaction Rules

Never include sensitive material in issues, pull requests, screenshots, or documentation:
- Account emails, passwords, OTPs, OAuth ID tokens, `btAccessToken` / `btRefreshToken`
- Full VINs (`LZW...`, `M3G...`), plate numbers, PDSNs, or vehicle Bluetooth names/MAC addresses (`Almaz-XXXXXX`, `XX:XX:XX:XX:XX:XX`)
- Private signing keystores (`*.keystore`, `*.jks`) or head-unit TLS material (`headunit.crt`, `headunit.key`)
- Raw `logcat` / packet captures without scrubbing notifications, SMS/WhatsApp previews, or GPS coordinates

---

## Physical Vehicle Safety Disclaimers

- **Always use projection features while parked** and follow local road laws.
- **Keep your physical car key with you** whenever relying on smartphone BLE keys.
- **Never start an internal-combustion vehicle in an enclosed space**, and always inspect actual vehicle/SDK status confirmation rather than assuming a command succeeded.
- No guarantee or warranty is provided (see [`LICENSE`](LICENSE)). You assume all risk when connecting software to your phone or vehicle.
