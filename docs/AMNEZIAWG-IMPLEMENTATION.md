# Proxya — AmneziaWG 3.1 integration

Status: embedded AWG engine, manual profile import/connect, and guarded VPS provisioning for Ubuntu 22.04/24.04 are implemented on the feature branch; real VPS/device validation is still required.

## User-selected profile

- VPS OS: Ubuntu 22.04/24.04
- SSH account: root
- SSH authentication: password entered interactively for first-time provisioning
- VPN: AmneziaWG 3.1 only
- Connect/disconnect: manual
- Routing: full tunnel or selected applications; domain/site rules are a separate layer

## Android engine integration

Use the upstream AmneziaWG Android `tunnel` library and its `org.amnezia.awg.backend.GoBackend`, not a second installed application.

Upstream source: https://github.com/amnezia-vpn/amneziawg-android

The upstream tunnel module is not a Maven artifact. It includes a CMake build, the amneziawg-go native implementation and the amneziawg-tools / elf-cleaner git submodules. Integration must pin an audited upstream commit and build all required ABIs in CI. Do not copy only Java classes or substitute ordinary WireGuard: that would omit the Amnezia obfuscation parameters.

The current Proxya `ProxyVpnService` remains the proxy backend. AWG mode uses the upstream `GoBackend` and its declared `GoBackend.VpnService`. Android allows only one active VPN interface for the app, so `AwgTunnelController` stops the proxy service before starting AWG. Never start both modes concurrently. The imported AWG profile is stored encrypted with Android Keystore; the main power button starts the selected backend manually. The AWG mode selector is separate from the existing proxy server list.

## Routing contract

- Full tunnel: route IPv4 and IPv6 through AWG; configure DNS and MTU from the imported profile.
- Selected apps: the controller injects `IncludedApplications` into the parsed AWG interface; upstream GoBackend applies the set with `VpnService.Builder.addAllowedApplication`. Fail closed if the set is empty or any selected package is no longer installed. The Proxya app package is removed from the allow-list.
- Site/domain rules: Android's per-app VPN routing is not domain routing. Domain rules require a DNS-aware policy layer, a resolver that observes queried domains, and explicit handling for encrypted DNS / hard-coded IP traffic. Do not promise complete site-level routing until that layer is implemented and tested.
- The Proxya app itself must be excluded from its own app-only tunnel when it needs to manage the server.

## Current implementation status

- Upstream AmneziaWG Android source is pinned as a recursive Git submodule at commit `ff15093bf3856fea0947923474870b86efb682f0` (upstream version 3.1.4).
- The `:awg-tunnel` Gradle module builds the upstream native Go and C/C++ libraries.
- The app can import a standard AWG `.conf` file or an Amnezia `vpn://` envelope, decode and validate it with the upstream parser, encrypt it with Android Keystore, select proxy or AWG mode, and start/stop the embedded backend manually.
- The in-app VPS wizard captures the SSH host key without sending a password, requires explicit fingerprint confirmation, pins the key, runs a read-only Ubuntu 22.04 и 24.04 preflight, and shows a separate installation plan before any changes.
- The bundled installer pins the Amnezia Protocols and Amnezia API commits, avoids `--force`, refuses unreviewed legacy AWG containers, installs the API on loopback only, creates the first AWG3 client, and returns its `vpn://` profile for encrypted storage. The SSH password is not persisted.
- CI has produced successful native release builds. This is a build check only; no physical-device handshake or real VPS provisioning test has been completed.
- Ongoing API client management, profile revocation, and site/domain routing are still pending.

## First-time Ubuntu 22.04 и 24.04 provisioning

1. Ask for VPS host, SSH port, username and password in a dedicated one-time setup screen. Never log or persist the password.
2. Connect over SSH and verify the host key. First connection must show the fingerprint and require explicit user confirmation; reject changed host keys.
3. Run read-only preflight first: OS/version, architecture, free disk/RAM, Docker status, firewall status, existing Amnezia containers, listening ports and existing API installation.
4. Show a review screen before any changes. Never remove/replace existing containers, firewall rules or VPN configs without explicit confirmation and a backup.
5. Install/verify AmneziaWG 3.1 using the upstream supported installation procedure for Ubuntu 22.04 и 24.04. Pin release/version and verify downloaded artifacts. Do not run opaque `curl | bash` commands without integrity/version checks.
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
