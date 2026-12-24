#!/usr/bin/env bash
set -euo pipefail

# Generates a persistent Android PKCS12 signing keystore using OpenSSL (no JDK needed)
# and prints the SHA-1 fingerprint needed for Google Cloud Console OAuth.

KEYSTORE_OUT="${1:-photo-drive-sync.p12}"
KEY_ALIAS="${KEY_ALIAS:-photodrivesync}"

if [[ -f "${KEYSTORE_OUT}" ]]; then
  echo "Erreur : ${KEYSTORE_OUT} existe déjà. Supprime-le ou choisis un autre nom." >&2
  exit 1
fi

read -r -s -p "Mot de passe pour la clé de signature (min. 6 caractères) : " STORE_PASS
echo ""
if [[ ${#STORE_PASS} -lt 6 ]]; then
  echo "Erreur : le mot de passe doit faire au moins 6 caractères." >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

openssl req -x509 -newkey rsa:2048 -sha256 -days 9125 -nodes \
  -keyout "${TMP_DIR}/key.pem" \
  -out "${TMP_DIR}/cert.pem" \
  -subj "/CN=PhotoDriveSync/O=Personal/C=FR" \
  2>/dev/null

openssl pkcs12 -export \
  -in "${TMP_DIR}/cert.pem" \
  -inkey "${TMP_DIR}/key.pem" \
  -name "${KEY_ALIAS}" \
  -out "${KEYSTORE_OUT}" \
  -passout "pass:${STORE_PASS}"

SHA1="$(openssl x509 -in "${TMP_DIR}/cert.pem" -noout -fingerprint -sha1 | cut -d= -f2)"

echo ""
echo "================================================================"
echo "Clé générée avec succès : ${KEYSTORE_OUT}"
echo "Ne partage JAMAIS ce fichier et ne le commit PAS dans Git !"
echo "================================================================"
echo ""
echo "1) Empreinte SHA-1 pour Google Cloud Console (OAuth Client Android) :"
echo "   Package : com.photodrivesync.app"
echo "   SHA-1   : ${SHA1}"
echo ""
echo "2) Secrets à ajouter dans GitHub (Settings -> Secrets -> Actions) :"
echo "   - ANDROID_KEY_ALIAS         = ${KEY_ALIAS}"
echo "   - ANDROID_KEYSTORE_PASSWORD = <ton mot de passe>"
echo "   - ANDROID_KEY_PASSWORD      = <ton mot de passe>"
echo "   - ANDROID_KEYSTORE_BASE64   = (résultat de la commande ci-dessous)"
echo ""
echo "   base64 -w 0 \"${KEYSTORE_OUT}\""
echo "================================================================"
