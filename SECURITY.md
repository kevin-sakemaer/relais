# Security Policy

## Supported Versions

Relais is currently in pre-1.0 development (`v0.x.x`). Security fixes are applied to the latest release published on [GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) and on `main`.

| Version | Supported |
| --- | --- |
| Latest `0.x.x` release | Yes |
| Older `0.x.x` releases | No (please upgrade) |

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues or pull requests.**

Submit suspected vulnerabilities privately via **GitHub Private Vulnerability Reporting**:

- [Open a private security advisory](https://github.com/kevin-sakemaer/relais/security/advisories/new)

When reporting, please include:

- Affected Relais version, platform, and commit SHA (if built from source).
- Description of the vulnerability and potential security or privacy impact.
- Minimal reproduction steps or proof of concept (scrubbed of personal data, real IPs, and real Reticulum destination hashes).
- Suggested mitigation or patch, if known.

Maintainers aim to acknowledge private reports promptly and coordinate fixes before public disclosure.

## Scope

Areas explicitly in scope:

- Cryptography, key generation, and storage formats in `:relais-core` (`Ed25519`, `X25519`, `HKDF-SHA256`, `AES-256-GCM`, `RELVAULT1` / `BLKVAULT1`, `RELBAK1`).
- Android Keystore / encrypted SQLite handling (`:app`) and Desktop OS keyring / vault integration (`:desktop`).
- Reticulum, LXMF, LXST, and NomadNet wire protocol parsers and handlers (`:reticulum-core`).
- Default-closed privacy gates for unknown incoming messages and calls.
- Release signing and supply-chain workflow security (`.github/workflows/`).

## Audit Status

Relais enforces automated unit test suites and 100% Kover line coverage gates on core cryptographic and domain boundaries (`:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`), plus live interop checks against upstream `rns==1.6.2`, `lxmf==1.3.2`, and `lxst==0.6.2`. However, **Relais has not yet undergone an independent third-party cryptographic audit**.
