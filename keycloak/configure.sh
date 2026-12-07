#!/bin/bash
# Runs once after every start of Keycloak (the "keycloak-config" service in compose.yaml).
# Keeps "Sign in with Google" in step with GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET from .env:
# on when both are set, off otherwise. The realm itself is created from drivemetrics-realm.json
# on the first start only, so this is how a key added later still takes effect.
set -euo pipefail
KC=/opt/keycloak/bin/kcadm.sh
REALM=drivemetrics

$KC config credentials --server http://keycloak:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null

if [ -n "${GOOGLE_CLIENT_ID:-}" ] && [ -n "${GOOGLE_CLIENT_SECRET:-}" ]; then
  # sent on standard input, so the secret never shows in a process list
  provider=$(cat <<EOF
{
  "alias": "google",
  "displayName": "Google",
  "providerId": "google",
  "enabled": true,
  "trustEmail": true,
  "firstBrokerLoginFlowAlias": "first broker login",
  "config": {
    "clientId": "$GOOGLE_CLIENT_ID",
    "clientSecret": "$GOOGLE_CLIENT_SECRET",
    "defaultScope": "openid profile email",
    "syncMode": "IMPORT"
  }
}
EOF
)
  if $KC get identity-provider/instances/google -r "$REALM" >/dev/null 2>&1; then
    echo "$provider" | $KC update identity-provider/instances/google -r "$REALM" -f -
  else
    echo "$provider" | $KC create identity-provider/instances -r "$REALM" -f -
  fi
  echo "Sign in with Google: on"
else
  $KC delete identity-provider/instances/google -r "$REALM" >/dev/null 2>&1 || true
  echo "Sign in with Google: off (set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET in .env)"
fi
