# `headunit.crt` / `headunit.key` — Provenance and Handling

## Source
- Upstream: [`alimorgaan/AA-Bridge`](https://github.com/alimorgaan/AA-Bridge/tree/main/app/src/main/assets/aa) (GPL-3.0), originally sourced from [`opencardev/aasdk`](https://github.com/opencardev/aasdk) (`cert/headunit.crt` and `cert/headunit.key`).
- Contents:
  - `headunit.crt`: JVC Kenwood leaf X.509 certificate issued by `Google Automotive Link`, followed by the `Google Automotive Link` CA certificate in PEM format.
    - Expected leaf SHA-256 fingerprint: `1C:0E:0E:F9:E6:72:DD:1A:63:AB:4D:61:AF:AA:89:96:A5:7C:A7:AA:96:6D:19:22:B9:7D:8F:93:85:EA:3C:35`
  - `headunit.key`: Matching 2048-bit RSA private key re-encoded as unencrypted PKCS#8 (`-----BEGIN PRIVATE KEY-----`) for Android `KeyFactory`.

## Repository & Local Override Policy
- `app/src/main/assets/aa/headunit.crt` and `app/src/main/assets/aa/headunit.key` are listed in `.gitignore` so third-party private key material is never committed to Git.
- For local personal debug builds, place those two files in `app/src/main/assets/aa/`.
- Alternatively, `AaIdentity` checks `Android/data/dev.wuling.essentials/files/aa/headunit.{crt,key}` on external app storage before falling back to APK assets, allowing replacement without rebuilding.
