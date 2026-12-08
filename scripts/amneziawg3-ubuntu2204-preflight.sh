#!/usr/bin/env bash
# Read-only preflight for Proxya's AmneziaWG 3.1 installer.
# This script intentionally makes NO changes to the VPS.
set -Eeuo pipefail

fail() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }
info() { printf '[INFO] %s\n' "$*"; }
found() { command -v "$1" >/dev/null 2>&1; }

[[ "${EUID}" -eq 0 ]] || fail "Run as root. No changes have been made."
[[ -r /etc/os-release ]] || fail "/etc/os-release is unavailable."

. /etc/os-release
info "Detected OS: ${PRETTY_NAME:-unknown}"
[[ "${ID:-}" == "ubuntu" && ( "${VERSION_ID:-}" == "22.04" || "${VERSION_ID:-}" == "24.04" ) ]] || fail "Supported systems: Ubuntu 22.04 LTS and Ubuntu 24.04 LTS. No changes have been made."
info "Supported release: Ubuntu ${VERSION_ID}"

info "Kernel: $(uname -r)"
info "Architecture: $(dpkg --print-architecture 2>/dev/null || uname -m)"

if found docker; then
  info "Docker: $(docker --version 2>/dev/null || true)"
  if docker compose version >/dev/null 2>&1; then
    info "Docker Compose plugin: $(docker compose version --short 2>/dev/null || true)"
  elif found docker-compose; then
    info "Docker Compose: $(docker-compose --version 2>/dev/null || true)"
  else
    info "Docker Compose: not detected"
  fi
  if docker info >/dev/null 2>&1; then
    info "Docker daemon: reachable"
    docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}' || true
  else
    info "Docker daemon: unavailable or not running"
  fi
else
  info "Docker: not installed"
fi

info "Potentially relevant services:"
for unit in docker ssh sshd wg-quick@wg0 amnezia-awg; do
  if command -v systemctl >/dev/null 2>&1 && systemctl list-unit-files "${unit}.service" --no-legend 2>/dev/null | grep -q .; then
    systemctl is-active "${unit}.service" 2>/dev/null | sed "s/^/  ${unit}: /" || true
  fi
done

info "Listening sockets (for conflict review):"
if found ss; then
  ss -lntup 2>/dev/null | sed -n '1,80p' || true
fi

info "Existing WireGuard/Amnezia-related containers:"
if found docker && docker info >/dev/null 2>&1; then
  docker ps -a --format '{{.Names}} {{.Image}}' | grep -Ei 'amnezia|wireguard|awg|xray' || info "No matching containers detected"
fi

cat <<'EOF'

PREFLIGHT ONLY — no packages installed, no firewall rules changed,
no containers restarted, no files modified, and no credentials requested.

Next installer stage must:
  1. verify the SSH host key against a fingerprint confirmed by the user;
  2. show a complete change plan and require explicit confirmation;
  3. preserve or back up any existing VPN installation;
  4. install only the pinned AmneziaWG 3.1/API versions;
  5. keep the management API private (SSH tunnel or authenticated TLS);
  6. provide a rollback path before applying changes.
EOF
