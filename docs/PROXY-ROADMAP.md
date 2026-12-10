# Proxya — proxy-only redesign roadmap

This branch is based on `main` and intentionally keeps Android `VpnService` as the local TUN adapter. It does not include AmneziaWG, VPS provisioning, SSH setup or the Amnezia API.

## Selected scope

- Midnight visual system, restrained smooth motion and Inter typography.
- Harden the current packet engine; add UDP/QUIC only where the upstream proxy supports UDP relay.
- Domain/site rules and per-app routing.
- Server health checks, automatic server selection, traffic statistics, connection history, encrypted backup/import and Android quick-settings tile.
- Credential migration, reduced secret lifetime, DNS/TLS hardening, leak testing, privacy-safe logs, biometric gate and fail-closed mode.

## Implementation stages

1. **Foundation and safety** — migrate legacy plaintext passwords to AES-GCM; fail closed if migration cannot be persisted; tighten TLS; bound/redact diagnostics; review network change handling.
2. **Transport correctness** — document current IPv4/TCP/DNS behavior; design UDP relay for SOCKS5 UDP ASSOCIATE; validate fragmentation, MTU, timeouts, resource caps and IPv6 policy. Do not claim UDP/QUIC support until tested end-to-end.
3. **Routing** — formalize rule precedence, normalize domains/IDN, handle DNS caching and TTLs, make app allowlists fail closed, and add tests.
4. **Reliability and observability** — probe servers through the selected proxy, automatic failover with hysteresis, traffic counters, bounded connection history and encrypted backup.
5. **Product design** — Midnight tokens, consistent vector iconography, typography, accessible controls, reduced-motion behavior and subtle transitions.
6. **Verification** — CI release build, unit tests, static checks, Android device matrix, DNS/IPv4/IPv6/UDP/QUIC leak tests and failure-mode tests.

## Known limitations in the current engine

- TUN packet parser accepts IPv4 only.
- TCP is proxied; non-DNS UDP (including QUIC) is dropped.
- IPv4 fragments are dropped.
- DNS forwarding currently uses protected system-network UDP sockets; this is not encrypted DNS and can expose DNS queries to the network provider.
- Domain rules depend on observing DNS A queries; direct-IP connections cannot be matched to domain rules.
- The IPv6 default route is installed but IPv6 packets are not processed by the engine. This is fail-closed but reduces compatibility.
- SOCKS5 TCP CONNECT and HTTP CONNECT are implemented; SOCKS5 UDP ASSOCIATE is not yet implemented.

## Security notes

- AES-256-GCM with an Android Keystore key remains the credential-at-rest mechanism.
- Legacy unprefixed credentials are migrated on read; connection is blocked if migration persistence fails.
- TLS proxy and external-IP probe sockets require TLS 1.2+ and HTTPS hostname verification.
- Java immutable strings cannot be reliably zeroized; cache lifetime is reduced when the activity stops, but this is best-effort memory hygiene, not guaranteed erasure.
- Android `VpnService` remains necessary for system-wide proxying and per-app routing. The selected `blockOnFail` mode is fail-closed; direct fallback is explicitly unsafe for privacy-sensitive use.
- Biometric lock and encrypted backup need additional UX, lifecycle and recovery design before implementation.
