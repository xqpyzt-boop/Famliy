#!/usr/bin/env bash
# Creates a throwaway certificate authority and a certificate for https://localhost.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build res/raw
openssl req -x509 -newkey rsa:2048 -nodes -days 7 -subj "/CN=Famliy test CA" \
    -addext "keyUsage=critical,keyCertSign,cRLSign" \
    -keyout build/ca.key -out build/ca.pem 2>/dev/null
openssl req -newkey rsa:2048 -nodes -subj "/CN=localhost" \
    -keyout build/server.key -out build/server.csr 2>/dev/null
printf 'subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\n' > build/server.ext
openssl x509 -req -in build/server.csr -CA build/ca.pem -CAkey build/ca.key -CAcreateserial \
    -days 7 -extfile build/server.ext -out build/server.pem 2>/dev/null
cp build/ca.pem res/raw/e2e_ca.pem
