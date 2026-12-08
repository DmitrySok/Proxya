# Proxya — AmneziaWG 3.1 integration

Status: engineering plan; no VPN engine or VPS installer is shipped by this document.

## User-selected profile

- VPS OS: Ubuntu 22.04
- SSH account: root
- SSH authentication: password entered interactively for first-time provisioning
- VPN: AmneziaWG 3.1 only
- Connect/disconnect: manual
- Routing: full tunnel or selected applications; domain/site rules are a separate layer

## Android engine integration

Use the upstream AmneziaWG Android `tunnel` library and its `org.amnezia.awg.backend.GoBackend`, not a second installed application.

Upstream source: https://github.com/amnezia-vpn/amneziawg-android

The upstream tunnel module is not a Maven artifact. It includes a CMake build, the amneziawg-go native implementation and the amneziawg-tools / elf-cleaner git submodules. Integration must pin an audited upstream commit and build all required ABIs in CI. Do not copy only Java classes or substitute ordinary WireGuard: that would omit the Amnezia obfuscation parameters.

The current Proxya `ProxyVpnService` already owns Android's VPN interface. Android permits one active VPN interface per app. Before enabling the AWG engine, refactor both modes behind one VPN controller and ensure exactly one service/backend owns `VpnService.Builder.establish()` at a time. Preserve proxy mode as a separate backend. Do not register two competing VPN services.

## Routing contract

- Full tunnel: route IPv4 and IPv6 through AWG; configure DNS and MTU from the imported profile.
- Selected apps: use `VpnService.Builder.addAllowedApplication` for the selected package set. Fail closed if the set is empty or every package is missing.
- Site/domain rules: Android's per-app VPN routing is not domain routing. Domain rules require a DNS-aware policy layer, a resolver that observes queried domains, and explicit handling for encrypted DNS / hard-coded IP traffic. Do not promise complete site-level routing until that layer is implemented and tested.
- The Proxya app itself must be excluded from its own app-only tunnel when it needs to manage the server.

## First-time Ubuntu 22.04 provisioning

1. Ask for VPS host, SSH port, username and password in a dedicated one-time setup screen. Never log or persist the password.
2. Connect over SSH and verify the host key. First connection must show the fingerprint and require explicit user confirmation; reject changed host keys.
3. Run read-only preflight first: OS/version, architecture, free disk/RAM, Docker status, firewall status, existing Amnezia containers, listening ports and existing API installation.
4. Show a review screen before any changes. Never remove/replace existing containers, firewall rules or VPN configs without explicit confirmation and a backup.
5. Install/verify AmneziaWG 3.1 using the upstream supported installation procedure for Ubuntu 22.04. Pin release/version and verify downloaded artifacts. Do not run opaque `curl | bash` commands without integrity/version checks.
6. Install the Amnezia API only after confirming compatibility with the installed AmneziaWG container. Keep it bound to loopback/private access; do not expose its privileged API port publicly.
7. Generate a random API key on the VPS. Prefer an SSH local port-forward for API traffic so the API key and management interface are not exposed to the public Internet.
8. Create one client profile through the API, retrieve the supported AWG3 configuration, validate it with the Android AWG config parser, and encrypt it at rest using Android Keystore.
9. Erase the transient SSH password from memory when setup ends. For later administration use a dedicated SSH key or re-authentication; never embed VPS or API credentials in the APK.

## API and profile lifecycle

The API is a management plane, not a packet tunnel. Use it for server/client provisioning, status, traffic and revocation. Use the embedded AWG engine for packet transport. Validate that the API's returned configuration preserves all AmneziaWG 3.1 obfuscation fields; do not assume a generic WireGuard config is sufficient.

## Release gates

- Build native libraries for every supported ABI (at minimum arm64-v8a; add armeabi-v7a only if upstream and device support are maintained).
- Confirm one and only one active Android VPN interface.
- Test manual connect/disconnect, process death, revoke, network handover, DNS, IPv4/IPv6, MTU and selected-app routing.
- Test site rules separately and document their limits.
- Do not publish an APK as AWG-capable until the real tunnel handshake and traffic tests pass on a physical Android device.
- Keep the existing release signing key; never replace it with a debug key for upgrade builds.
