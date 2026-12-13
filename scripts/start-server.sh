#!/usr/bin/env bash
# Runs the server on this computer under the project's public https address, for the release
# APK on any phone, anywhere. macOS and Linux; on Windows use start-server.ps1.
#
# Needs Docker Desktop (running) and a .env file in the project folder with PUBLIC_URL and
# NGROK_AUTHTOKEN (see .env.example and the README, "Run on a phone, anywhere").
#
#   1. Writes KEYCLOAK_URL=<PUBLIC_URL> to .env: Keycloak puts this address in every sign-in
#      token and the server accepts only tokens that carry it.
#   2. Creates a support team key in .env if there is none.
#   3. Builds the server and starts PostgreSQL, Keycloak, the server, the proxy and the ngrok
#      tunnel with docker compose (the first start takes a few minutes).
#   4. Checks the server and Keycloak through the public address, as the phone reaches them.
#
# Only one computer can hold the public address at a time: stop it on the other one first
# (docker compose --profile public down).
#
#   ./scripts/start-server.sh
set -euo pipefail
cd "$(dirname "$0")/.."
env_file=.env

if [ ! -f "$env_file" ]; then
  echo "No .env file in $(pwd). Copy .env.example to .env and fill in PUBLIC_URL and NGROK_AUTHTOKEN (README, 'Run on a phone, anywhere')." >&2
  exit 1
fi

env_value() { grep -E "^[[:space:]]*$1[[:space:]]*=" "$env_file" | tail -n 1 | sed -E "s/^[^=]*=[[:space:]]*//; s/[[:space:]\"]*\r?$//; s/^\"//"; }
set_env_value() {
  grep -vE "^[[:space:]]*$1[[:space:]]*=" "$env_file" > "$env_file.tmp" || true
  echo "$1=$2" >> "$env_file.tmp"
  mv "$env_file.tmp" "$env_file"
}

public_url=$(env_value PUBLIC_URL)
token=$(env_value NGROK_AUTHTOKEN)
if [ -z "$public_url" ] || [ -z "$token" ]; then
  echo '.env needs PUBLIC_URL and NGROK_AUTHTOKEN (README, "Run on a phone, anywhere").' >&2
  exit 1
fi
case "$public_url" in https://*) ;; *) public_url="https://$public_url" ;; esac
public_url=${public_url%/}

set_env_value PUBLIC_URL "$public_url"
set_env_value KEYCLOAK_URL "$public_url"
support_key=$(env_value SUPPORT_AGENT_KEY)
if [ -z "$support_key" ]; then
  support_key=$(LC_ALL=C tr -dc 'a-z0-9' < /dev/urandom | head -c 20)
  set_env_value SUPPORT_AGENT_KEY "$support_key"
fi
echo "Public address: $public_url"

echo 'Building the server and starting everything (the first time takes a few minutes)...'
docker compose --profile public up --build -d --wait

# the public address, as the phone reaches it (the header skips ngrok's warning page for this check)
health=''
for _ in $(seq 1 30); do
  health=$(curl -fsS -H 'ngrok-skip-browser-warning: 1' "$public_url/health" 2>/dev/null) && break
  sleep 2
done
if [ -z "$health" ]; then
  echo "No answer from $public_url/health. See: docker compose --profile public logs tunnel" >&2
  exit 1
fi
issuer=$(curl -fsS -H 'ngrok-skip-browser-warning: 1' "$public_url/realms/drivemetrics/.well-known/openid-configuration" |
  sed -E 's/.*"issuer":"([^"]*)".*/\1/')
echo "Server:   $public_url/health -> $health"
echo "Keycloak: tokens are issued by $issuer"
if [ "$issuer" != "$public_url/realms/drivemetrics" ]; then
  echo "Keycloak still issues tokens for $issuer; run 'docker compose --profile public up -d --force-recreate keycloak server'." >&2
  exit 1
fi

echo
echo 'Ready. Phones with the release APK built for this address can sign in now.'
echo "Support team page: $public_url/support   key: $support_key"
echo 'Keep this computer awake. Stop with: docker compose --profile public down'
