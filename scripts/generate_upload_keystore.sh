#!/usr/bin/env bash
set -euo pipefail

# Generates a fresh PKCS12 upload keystore for Google Play App Signing
# and writes local keystore.properties (both are gitignored).

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEYSTORE_PATH="${ROOT_DIR}/upload-keystore.jks"
PROPS_PATH="${ROOT_DIR}/keystore.properties"

if [[ -f "${KEYSTORE_PATH}" ]]; then
  echo "Keystore already exists at ${KEYSTORE_PATH}. Refusing to overwrite."
  exit 1
fi

PASS="${1:-$(openssl rand -base64 24 | tr -dc 'A-Za-z0-9' | head -c 24)}"
ALIAS="clickpro-upload"

keytool -genkeypair \
  -v \
  -storetype PKCS12 \
  -keystore "${KEYSTORE_PATH}" \
  -alias "${ALIAS}" \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -storepass "${PASS}" \
  -keypass "${PASS}" \
  -dname "CN=Abhay Prakash, OU=ClickPro, O=ClickPro, L=San Francisco, ST=CA, C=US"

cat > "${PROPS_PATH}" <<EOF
storeFile=upload-keystore.jks
storePassword=${PASS}
keyAlias=${ALIAS}
keyPassword=${PASS}
EOF
chmod 600 "${KEYSTORE_PATH}" "${PROPS_PATH}"

echo "Created ${KEYSTORE_PATH} and ${PROPS_PATH} (chmod 600, gitignored)."
echo "IMPORTANT: Back up ${KEYSTORE_PATH} and ${PROPS_PATH} securely outside this machine!"
