#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "$0")"
umask 077
host=mail.playly.space
gateway=${TRAEFIK_CONTAINER:-ruk-traefik-1}
resolver=${TRAEFIK_ACME_RESOLVER:-letsencrypt}
exec 9>.certificate.lock
flock -n 9 || exit 0

tmp=$(mktemp -d tls/.certificate.XXXXXXXX)
trap 'rm -rf -- "$tmp"' EXIT

record=$(docker exec "$gateway" cat /letsencrypt/acme.json | jq -ce --arg host "$host" --arg resolver "$resolver" '
    .[$resolver].Certificates[] | select(.domain.main == $host)
')
jq -er '.certificate' <<< "$record" | base64 -d > "$tmp/fullchain.pem"
jq -er '.key' <<< "$record" | base64 -d > "$tmp/privkey.pem"

openssl x509 -in "$tmp/fullchain.pem" -checkend 3600 -noout >/dev/null
openssl x509 -in "$tmp/fullchain.pem" -checkhost "$host" -noout | grep -q 'does match certificate'
cmp <(openssl x509 -in "$tmp/fullchain.pem" -pubkey -noout) \
    <(openssl pkey -in "$tmp/privkey.pem" -pubout)
openssl verify -verify_hostname "$host" -untrusted "$tmp/fullchain.pem" "$tmp/fullchain.pem" >/dev/null

if ! cmp -s "$tmp/fullchain.pem" tls/fullchain.pem || ! cmp -s "$tmp/privkey.pem" tls/privkey.pem; then
    touch tls/.restart-pending
    mv -f "$tmp/fullchain.pem" tls/fullchain.pem
    mv -f "$tmp/privkey.pem" tls/privkey.pem
fi
if [[ -f tls/.restart-pending ]]; then
    docker compose restart mail
    rm -f tls/.restart-pending
fi
