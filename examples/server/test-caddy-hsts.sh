#!/bin/sh
# Run in a disposable Caddy container with no network or published ports.
set -eu

export PROSUNA_HOSTNAME=https://prosuna.example.test:19443
export XDG_DATA_HOME=/tmp/caddy-hsts-data

case "$1" in
    default) unset PROSUNA_HSTS_POLICY; expected='max-age=31536000' ;;
    empty) export PROSUNA_HSTS_POLICY=''; expected='max-age=31536000' ;;
    test) export PROSUNA_HSTS_POLICY='max-age=300'; expected=$PROSUNA_HSTS_POLICY ;;
    existing)
        export PROSUNA_HSTS_POLICY='max-age=31536000; includeSubDomains'
        expected=$PROSUNA_HSTS_POLICY
        ;;
    *) exit 2 ;;
esac

caddy adapt --config /etc/caddy/Caddyfile --adapter caddyfile --validate >/dev/null

# Supply a local certificate and mock upstreams. The API upstream is unavailable
# so the reverse proxy must also send the HSTS policy on its error response.
{
    printf '{\n  http_port 19080\n  https_port 19443\n}\n'
    sed \
        -e '/^{$PROSUNA_HOSTNAME} {/a\    tls internal' \
        -e 's/keycloak:8080/127.0.0.1:19081/g' \
        -e 's/prosuna_app:8080/127.0.0.1:19081/g' \
        -e 's/prosuna_api:9595/127.0.0.1:19082/g' \
        -e 's/lb_try_duration 30s/lb_try_duration 0s/g' \
        /etc/caddy/Caddyfile
    cat <<'UPSTREAM'
http://127.0.0.1:19081 {
    header Strict-Transport-Security "max-age=63072000; includeSubDomains"
    respond "synthetic upstream" 200
}
UPSTREAM
} >/tmp/Caddyfile.hsts-test

caddy run --config /tmp/Caddyfile.hsts-test --adapter caddyfile >/tmp/caddy-hsts.log 2>&1 &
server_pid=$!
trap 'kill "$server_pid" 2>/dev/null || true; wait "$server_pid" 2>/dev/null || true' EXIT

request() {
    curl --silent --show-error --max-time 3 --noproxy '*' \
        --cacert "$XDG_DATA_HOME/caddy/pki/authorities/local/root.crt" \
        --resolve prosuna.example.test:19443:127.0.0.1 \
        --resolve prosuna.example.test:19080:127.0.0.1 \
        --dump-header /tmp/caddy-hsts-headers --output /dev/null --write-out '%{http_code}' "$1"
}

for attempt in $(seq 1 40); do
    if [ "$(request "$PROSUNA_HOSTNAME/" 2>/dev/null)" = 200 ]; then break; fi
    if [ "$attempt" = 40 ]; then cat /tmp/caddy-hsts.log; exit 1; fi
    sleep 0.25
done

check_response() {
    code=$(request "$1")
    if [ "$code" != "$2" ]; then
        printf 'Expected HTTP %s, got %s for %s\n' "$2" "$code" "$1" >&2
        exit 1
    fi

    actual=$(tr -d '\r' </tmp/caddy-hsts-headers |
        awk 'tolower($0) ~ /^strict-transport-security:/ { sub(/^[^:]+:[ \t]*/, ""); print "HSTS " $0 }')
    if [ "$actual" != "$3" ]; then
        printf 'Unexpected HSTS headers on %s\n' "$1" >&2
        cat /tmp/caddy-hsts-headers >&2
        exit 1
    fi
}

check_response "$PROSUNA_HOSTNAME/" 200 "HSTS $expected"
check_response "$PROSUNA_HOSTNAME/staff" 200 "HSTS $expected"
check_response "$PROSUNA_HOSTNAME/idp/realms/staff/.well-known/openid-configuration" 200 "HSTS $expected"
check_response "$PROSUNA_HOSTNAME/security.txt" 301 "HSTS $expected"
check_response "$PROSUNA_HOSTNAME/api/test" 502 "HSTS $expected"
check_response 'http://prosuna.example.test:19080/' 308 ''
printf 'Caddy HSTS policy (%s) passed: %s\n' "$1" "$expected"
