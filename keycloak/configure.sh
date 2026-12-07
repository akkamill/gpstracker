#!/bin/bash
# Runs once after every start of Keycloak (the "keycloak-config" service in compose.yaml), so
# settings that come from .env, or that were added after the realm was first created, always
# match. The realm itself is created from drivemetrics-realm.json on the first start only.
#
# - the app's client may use the password grant: the app has its own sign-in form and sends the
#   email and password straight to Keycloak, which answers with tokens
# - the server's client ("drivemetrics-server", secret SIGN_IN_CLIENT_SECRET) may create users,
#   for the app's own Create account form
# - "Sign in with Google" is on when GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET are set, off otherwise
#
# Secrets are sent on standard input, so they never show in a process list.
set -euo pipefail
KC=/opt/keycloak/bin/kcadm.sh
REALM=drivemetrics

$KC config credentials --server http://keycloak:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null

client_id() { $KC get clients -r "$REALM" -q "clientId=$1" --fields id --format csv --noquotes; }

# the app: its own form sends the password to the token endpoint
app=$(client_id drivemetrics-app)
# the app's name as shown by Keycloak (the realm file only applies on the very first start)
echo '{"displayName": "Drivo"}' | $KC update "realms/$REALM" -f -
echo '{"name": "Drivo app", "directAccessGrantsEnabled": true}' | $KC update "clients/$app" -r "$REALM" -f -
echo "App sign-in form: on"

# the server: creates users for the app's Create account form
server_client=$(cat <<EOF
{
  "clientId": "drivemetrics-server",
  "name": "Drivo server",
  "description": "The project's server. Creates users for the app's own Create account form.",
  "enabled": true,
  "publicClient": false,
  "secret": "$SIGN_IN_CLIENT_SECRET",
  "serviceAccountsEnabled": true,
  "standardFlowEnabled": false,
  "directAccessGrantsEnabled": false,
  "implicitFlowEnabled": false
}
EOF
)
server=$(client_id drivemetrics-server)
if [ -z "$server" ]; then
  echo "$server_client" | $KC create clients -r "$REALM" -f -
else
  echo "$server_client" | $KC update "clients/$server" -r "$REALM" -f -
fi
$KC add-roles -r "$REALM" --uusername service-account-drivemetrics-server \
  --cclientid realm-management --rolename manage-users --rolename view-users
echo "Server may create users: on"

if [ -n "${GOOGLE_CLIENT_ID:-}" ] && [ -n "${GOOGLE_CLIENT_SECRET:-}" ]; then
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
    "prompt": "select_account",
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
