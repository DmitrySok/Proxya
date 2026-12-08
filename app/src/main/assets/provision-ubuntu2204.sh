#!/usr/bin/env bash
# Proxya personal VPS provisioner for Ubuntu 22.04 and 24.04.
# Run only after the user has reviewed and confirmed the plan over pinned SSH.
set -Eeuo pipefail
umask 077

readonly AWG_REPO="https://github.com/kyoresuas/amnezia-protocols.git"
readonly AWG_COMMIT="9c6e9b6198b9a844682615e79f401f7ac327134e"
readonly API_REPO="https://github.com/kyoresuas/amnezia-api.git"
readonly API_COMMIT="971b373892567a2fed25ca73edbfebcf70458f12"
readonly API_VERSION="2.0.0"
readonly API_DIR="/opt/amnezia-api"
readonly AWG_CONTAINER="amnezia-awg2"
AWG_PORT="${PROXYA_AWG_PORT:-55424}"
readonly AWG_SUBNET="${PROXYA_AWG_SUBNET:-10.8.0.0}"
readonly SERVER_IP="${PROXYA_SERVER_IP:-}"

log() { printf '[Proxya] %s\n' "$*"; }
die() { printf '[Proxya] ERROR: %s\n' "$*" >&2; exit 1; }
need_root() { [[ "${EUID}" -eq 0 ]] || die "Run as root."; }

need_root
[[ -r /etc/os-release ]] || die "Cannot identify operating system."
. /etc/os-release
[[ "${ID:-}" == "ubuntu" && ( "${VERSION_ID:-}" == "22.04" || "${VERSION_ID:-}" == "24.04" ) ]] || die "Supported systems: Ubuntu 22.04 LTS and Ubuntu 24.04 LTS."

[[ "$AWG_PORT" =~ ^[0-9]{1,5}$ ]] && (( AWG_PORT >= 1 && AWG_PORT <= 65535 ))   || die "Invalid AWG UDP port."
[[ "$AWG_SUBNET" =~ ^([0-9]{1,3}\.){3}[0-9]{1,3}$ ]] || die "Invalid AWG subnet."

export DEBIAN_FRONTEND=noninteractive

apt_refresh() {
  local attempt
  for attempt in 1 2 3; do
    if apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30 update; then
      return 0
    fi
    log "APT index refresh failed (attempt $attempt/3); cleaning stale lists and retrying."
    rm -rf /var/lib/apt/lists/*
    sleep "$((attempt * 3))"
  done
  die "Could not refresh APT package indexes. Check VPS DNS/network and Ubuntu repository configuration."
}

apt_install() {
  local attempt
  for attempt in 1 2 3; do
    apt_refresh
    if apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30 install -y --fix-missing "$@"; then
      return 0
    fi
    log "APT package installation failed (attempt $attempt/3); refreshing indexes before retry."
    apt-get clean
    rm -rf /var/lib/apt/lists/*
    sleep "$((attempt * 3))"
  done
  die "Could not install required packages: $*"
}

install_docker() {
  log "Installing Docker Engine and Compose plugin."
  apt_install ca-certificates curl gnupg git openssl iproute2
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg     | gpg --dearmor --yes -o /etc/apt/keyrings/docker.gpg
  chmod a+r /etc/apt/keyrings/docker.gpg
  printf 'deb [arch=%s signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu %s stable\n' \
    "$(dpkg --print-architecture)" "$VERSION_CODENAME"     > /etc/apt/sources.list.d/docker.list
  apt_install docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  systemctl enable --now docker
}

if ! command -v git >/dev/null 2>&1 || ! command -v curl >/dev/null 2>&1; then
  apt_install git curl ca-certificates
fi
apt_install openssl iproute2 jq
if ! command -v docker >/dev/null 2>&1; then
  install_docker
fi
command -v docker >/dev/null 2>&1 || die "Docker is unavailable."
docker info >/dev/null 2>&1 || systemctl start docker
docker info >/dev/null 2>&1 || die "Docker daemon is unavailable."
if ! docker compose version >/dev/null 2>&1; then
  apt_install docker-compose-plugin || apt_install docker-compose-v2
fi
docker compose version >/dev/null 2>&1 || die "Docker Compose plugin is missing."

# Do not replace an existing VPN container: --force would rotate the server identity
# and invalidate every previously issued client profile.
if docker container inspect "$AWG_CONTAINER" >/dev/null 2>&1; then
  docker start "$AWG_CONTAINER" >/dev/null
  docker exec "$AWG_CONTAINER" test -s /opt/amnezia/awg/awg0.conf     || die "Existing $AWG_CONTAINER has no AWG config; manual review required."
  docker exec "$AWG_CONTAINER" grep -qi '^HeaderProtectionKey' /opt/amnezia/awg/awg0.conf     || die "Existing $AWG_CONTAINER is not confirmed as AWG 3.1; refusing destructive upgrade."
  docker exec "$AWG_CONTAINER" grep -qi '^ContentPaddingAddition' /opt/amnezia/awg/awg0.conf \
    || die "Existing container lacks AWG 3.1 parameters; manual upgrade required."
  docker exec "$AWG_CONTAINER" grep -qi '^RandomTrailers' /opt/amnezia/awg/awg0.conf \
    || die "Existing container lacks AWG 3.1 RandomTrailers; manual review required."
  AWG_PORT="$(docker exec "$AWG_CONTAINER" awk -F= '/^[[:space:]]*ListenPort[[:space:]]*=/{gsub(/[[:space:]]/, "", $2); print $2; exit}' /opt/amnezia/awg/awg0.conf)"
  [[ "$AWG_PORT" =~ ^[0-9]{1,5}$ ]] || die "Could not read the existing AWG UDP port."
  log "Existing AmneziaWG 3.1 container detected and preserved."
else
  if docker container inspect amnezia-awg >/dev/null 2>&1; then
    die "Legacy amnezia-awg container exists. Automatic parallel install is blocked until its subnet and ports are reviewed."
  fi
  if ss -H -lun 2>/dev/null | awk '{print $5}' | grep -Eq "[:.]$AWG_PORT$"; then
    die "UDP port $AWG_PORT is already in use; choose another port before installation."
  fi
  if docker network ls --format '{{.Name}}' | grep -qx 'amnezia-dns-net'; then
    log "Existing amnezia-dns-net network will be reused."
  else
    for network in $(docker network ls -q); do
      subnet="$(docker network inspect -f '{{range .IPAM.Config}}{{.Subnet}} {{end}}' "$network" 2>/dev/null || true)"
      [[ "$subnet" == *"172.29.172.0/24"* ]] && die "Docker subnet 172.29.172.0/24 is already allocated."
    done
  fi
  tmp="$(mktemp -d)"
  trap 'rm -rf "$tmp"' EXIT
  log "Fetching pinned Amnezia Protocols source."
  git -C "$tmp" init -q
  git -C "$tmp" remote add origin "$AWG_REPO"
  git -C "$tmp" fetch --depth 1 origin "$AWG_COMMIT"
  git -C "$tmp" checkout --detach -q FETCH_HEAD
  log "Installing AmneziaWG 3.1 in the default Amnezia-compatible container."
  bash "$tmp/install.sh" awg --port "$AWG_PORT" --subnet "$AWG_SUBNET" --cidr 24
  docker exec "$AWG_CONTAINER" grep -qi '^HeaderProtectionKey' /opt/amnezia/awg/awg0.conf     || die "AWG 3.1 verification failed after installation."
  rm -rf "$tmp"
  trap - EXIT
fi

published_awg_port="$(docker port "$AWG_CONTAINER" "$AWG_PORT/udp" 2>/dev/null || true)"
[[ "$published_awg_port" == *":$AWG_PORT" ]] || die "Container $AWG_CONTAINER does not publish host UDP port $AWG_PORT; manual review required."

# Refuse to adopt an unrelated API container or a process already bound to the local API port.
if docker container inspect amnezia-api >/dev/null 2>&1 && [[ ! -f "$API_DIR/.env" ]]; then
  die "An amnezia-api container exists but its .env is not at $API_DIR; manual review required."
fi
if ! docker container inspect amnezia-api >/dev/null 2>&1 \
    && ss -H -lnt 2>/dev/null | awk '{print $4}' | grep -Eq '(^|:)4001$'; then
  die "TCP port 4001 is already occupied; refusing to replace another local service."
fi

# Install the management API on loopback only. No public API port or Nginx is opened.
if [[ ! -d "$API_DIR" ]]; then
  tmp="$(mktemp -d)"
  git -C "$tmp" init -q
  git -C "$tmp" remote add origin "$API_REPO"
  git -C "$tmp" fetch --depth 1 origin "$API_COMMIT"
  git -C "$tmp" checkout --detach -q FETCH_HEAD
  install -d -m 0700 "$API_DIR"
  cp -a "$tmp/." "$API_DIR/"
  rm -rf "$tmp"
fi
[[ -f "$API_DIR/docker-compose.ghcr.yml" ]] || die "$API_DIR exists but is not a valid API checkout; refusing overwrite."
touch "$API_DIR/.env"
chmod 600 "$API_DIR/.env"

get_env() {
  local key="$1"
  sed -n "s/^$key=//p" "$API_DIR/.env" | head -n 1
}
set_env_default() {
  local key="$1" value="$2"
  if ! grep -q "^$key=" "$API_DIR/.env"; then
    printf '%s=%s\n' "$key" "$value" >> "$API_DIR/.env"
  fi
}

API_KEY="$(get_env FASTIFY_API_KEY)"
if [[ ! "$API_KEY" =~ ^[A-Fa-f0-9]{64,}$ ]]; then
  API_KEY="$(openssl rand -hex 32)"
  sed -i '/^FASTIFY_API_KEY=/d' "$API_DIR/.env"
  printf 'FASTIFY_API_KEY=%s\n' "$API_KEY" >> "$API_DIR/.env"
fi
set_env_default SERVER_ID "$(cat /proc/sys/kernel/random/uuid)"
set_env_default SERVER_NAME "Proxya personal"
set_env_default SERVER_PUBLIC_HOST "$SERVER_IP"
current_protocols="$(get_env PROTOCOLS_ENABLED)"
if [[ ",$current_protocols," != *",amneziawg3,"* ]]; then
  sed -i '/^PROTOCOLS_ENABLED=/d' "$API_DIR/.env"
  if [[ -n "$current_protocols" ]]; then
    printf 'PROTOCOLS_ENABLED=%s,amneziawg3\n' "$current_protocols" >> "$API_DIR/.env"
  else
    printf 'PROTOCOLS_ENABLED=amneziawg3\n' >> "$API_DIR/.env"
  fi
fi
set_env_default DOCKER_GID "$(stat -c '%g' /var/run/docker.sock)"
set_env_default AMNEZIA_API_VERSION "$API_VERSION"

# Preserve any existing API install. Only start/update its pinned compose service.
cd "$API_DIR"
docker compose -f docker-compose.ghcr.yml up -d

ready=0
for _ in $(seq 1 40); do
  if curl -fsS --max-time 2 http://127.0.0.1:4001/healthz >/dev/null 2>&1; then
    ready=1
    break
  fi
  sleep 2
done
[[ "$ready" -eq 1 ]] || die "Amnezia API did not become healthy on loopback port 4001."

CLIENT_NAME="Proxya-Android"
request_body="$(jq -nc --arg name "$CLIENT_NAME" '{clientName:$name, protocol:"amneziawg3", expiresAt:null}')"
create_response="$(curl -fsS --max-time 30 -X POST http://127.0.0.1:4001/clients \
  -H "x-api-key: $API_KEY" \
  -H 'Content-Type: application/json' \
  -d "$request_body")"
VPN_URI="$(printf '%s' "$create_response" | jq -r '.client.config // .config // empty')"
CLIENT_ID="$(printf '%s' "$create_response" | jq -r '.client.id // .client.clientId // .id // empty')"
[[ "$VPN_URI" == vpn://* ]] || die "API did not return a vpn:// AWG3 profile."

log "Provisioning completed. API is bound to 127.0.0.1:4001 only."
printf 'PROXYA_API_KEY=%s\n' "$API_KEY"
printf 'PROXYA_AWG_PORT=%s\n' "$AWG_PORT"
printf 'PROXYA_CLIENT_ID=%s\n' "$CLIENT_ID"
printf 'PROXYA_VPN_URI=%s\n' "$VPN_URI"
