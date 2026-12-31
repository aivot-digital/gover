#!/usr/bin/env bash
set -euo pipefail

# Run tests with a temporary backend, leaving the developer's services running.
umask 077
repo=$(cd "$(dirname "$0")/../../.." && pwd)
suite=${1:-}
case "$suite" in
    automatic-tasks|data-history|process-export|user-deletion|dynamic-assignment|process-interventions|data-review) shift ;;
    organization|department-deletion|data-objects|configuration|public-directory|select-lists) shift ;;
    account-overview|notifications|assignment-mails|user-sync|storage|file-search) shift ;;
    *) echo 'Supply one isolated test area. See playwright/README.md.' >&2; exit 2 ;;
esac
for variable in E2E_ISOLATED_ORIGIN E2E_WRITE_ORIGIN E2E_BASE_URL; do
    if [[ ${!variable:-} != 'http://localhost:9595' ]]; then
        echo "Explicit loopback approval required in $variable." >&2
        exit 2
    fi
done
: "${E2E_STAFF_USERNAME:?Set the dedicated test account email}"
: "${E2E_STAFF_PASSWORD:?Set the dedicated test account password}"
compose="$repo/development/compose.yml"
slot=0
if [[ "$suite" == automatic-tasks ]]; then
    slot=${PROSUNA_E2E_ISOLATED_SLOT:-0}
    [[ "$slot" =~ ^[0-2]$ ]] || exit 2
fi
redis_db=$((15 - slot))
marker="dza_$(uuidgen | tr '[:upper:]' '[:lower:]' | tr -d '-' | cut -c1-12)"
run_dir=$(mktemp -d "${TMPDIR:-/tmp}/prosuna-${marker}.XXXXXX")
label="isolated-$marker"
report_dir="$repo/app/test-results/provision/$label"
mkdir -p "$report_dir" "$run_dir/data/assets" "$run_dir/data/attachments"
ln -s "$repo/default-assets" "$run_dir/default-assets"

set -a
source "$repo/development/prosuna.env"
set +a

db_created=0
vhost_created=0
redis_reserved=0
proxy_pid=''
gate_pid=''
backend_control="$run_dir/backend-control.sh"

cleanup() {
    set +e
    if [[ -n "$proxy_pid" ]]; then kill "$proxy_pid" 2>/dev/null; wait "$proxy_pid" 2>/dev/null; fi
    if [[ -f "$backend_control" ]]; then bash "$backend_control" stop; fi
    if [[ -n "$gate_pid" ]]; then kill "$gate_pid" 2>/dev/null; wait "$gate_pid" 2>/dev/null; fi
    if [[ "$vhost_created" == 1 ]]; then docker compose -f "$compose" exec -T message-broker rabbitmqctl delete_vhost "$marker"; fi
    if [[ "$db_created" == 1 ]]; then docker compose -f "$compose" exec -T prosuna-database dropdb -U prosuna --if-exists --force "$marker"; fi
    if [[ "$redis_reserved" == 1 ]]; then
        owner=$(docker compose -f "$compose" exec -T cache redis-cli -n "$redis_db" GET dza-isolated-owner)
        if [[ "$owner" == "$marker" ]]; then docker compose -f "$compose" exec -T cache redis-cli -n "$redis_db" FLUSHDB; fi
    fi
    rm -rf "$run_dir"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# Check launcher compatibility before reserving Redis or creating any services or databases.
if [[ ! -f "$repo/backend/target/classes/de/aivot/prosuna/backend/process/models/TaskAssignmentSelection.class" ]]; then
    echo 'Compile the current backend branch before running the isolated tests.' >&2
    exit 1
fi
mvn --batch-mode -o --file "$repo/backend/pom.xml" dependency:build-classpath -Dmdep.outputFile="$run_dir/classpath" -DincludeScope=runtime > "$report_dir/classpath.log" 2>&1

export DZA_ISOLATED_DIR="$run_dir"
export DZA_MARKER="$marker"
export DZA_BACKEND_LOG="$report_dir/backend.log"
export DZA_CLASS_PATH="$repo/backend/target/classes:$(cat "$run_dir/classpath")"
export DZA_MAIN=de.aivot.prosuna.backend.ProsunaBackendApplication
if [[ "$suite" == automatic-tasks || "$suite" == data-history ]]; then
    export PROSUNA_E2E_STAFF_BUILD="$repo/app/build/staff"
    export PROSUNA_E2E_CUSTOMER_BUILD="$repo/app/build/customer"
    export PROSUNA_PROCESS_WORK_DISPATCH_INTERVAL=PT2S
fi
if [[ "$suite" == data-history && -n ${PROSUNA_E2E_GOTENBERG_PORT:-} ]]; then
    if [[ ! "$PROSUNA_E2E_GOTENBERG_PORT" =~ ^[1-9][0-9]{0,4}$ || "$PROSUNA_E2E_GOTENBERG_PORT" -gt 65535 ]]; then
        echo 'Supply a local renderer port between 1 and 65535.' >&2
        exit 2
    fi
    export PROSUNA_GOTENBERG_HOST=127.0.0.1
    export PROSUNA_GOTENBERG_PORT="$PROSUNA_E2E_GOTENBERG_PORT"
fi
if [[ "$suite" == automatic-tasks ]]; then
    export PROSUNA_E2E_FAULT_DIR="$run_dir"
    export PROSUNA_AI_READ_TIMEOUT_SECONDS=60
    export PROSUNA_E2E_AI_TIMEOUT="$PROSUNA_AI_READ_TIMEOUT_SECONDS"
    javac -proc:none -cp "$DZA_CLASS_PATH" -d "$run_dir" "$repo/app/playwright/infrastructure/FaultLauncher.java"
    export DZA_CLASS_PATH="$run_dir:$DZA_CLASS_PATH"
    export DZA_MAIN=FaultLauncher
fi
if [[ "$suite" == user-deletion || "$suite" == assignment-mails || "$suite" == user-sync ]]; then
    export PROSUNA_E2E_SYNC_DIR="$run_dir"
    javac -proc:none -cp "$DZA_CLASS_PATH" -d "$run_dir" "$repo/app/playwright/infrastructure/SyncLauncher.java"
    export DZA_CLASS_PATH="$run_dir:$DZA_CLASS_PATH"
    export DZA_MAIN=SyncLauncher
fi

# Only the selected backend receives the temporary address. A private ready file
# lets the OS allocate a free loopback port and keeps configuration out of HTTP.
start_gate() {
    local kind="$1"
    node "$repo/app/playwright/infrastructure/isolated-gate.mjs" "$kind" > "$report_dir/$kind.log" 2>&1 &
    gate_pid=$!
    for attempt in {1..15}; do
        if ! kill -0 "$gate_pid" 2>/dev/null; then break; fi
        if [[ -s "$run_dir/$kind.ready" ]]; then
            gate_port=$(cat "$run_dir/$kind.ready")
            [[ "$gate_port" =~ ^[1-9][0-9]{0,4}$ && "$gate_port" -le 65535 ]] && return 0
        fi
        sleep 1
    done
    echo "The local $kind gate did not start. See the private provisioning log." >&2
    exit 1
}
if [[ "$suite" == assignment-mails ]]; then
    start_gate smtp
    export PROSUNA_SMTP_HOST=127.0.0.1
    export PROSUNA_SMTP_PORT="$gate_port"
elif [[ "$suite" == user-sync ]]; then
    start_gate directory
    keycloak_path=$(node -e 'process.stdout.write(new URL(process.env.PROSUNA_KEYCLOAK_OIDC_HOSTNAME).pathname.replace(/\/$/, ""))')
    export PROSUNA_KEYCLOAK_OIDC_INTERNAL_HOSTNAME="http://127.0.0.1:$gate_port$keycloak_path"
fi

if [[ $(docker compose -f "$compose" exec -T cache redis-cli -n "$redis_db" DBSIZE) != 0 ]]; then
    echo "Redis database $redis_db is in use. Select an unused dedicated test database before running." >&2
    exit 1
fi
if [[ $(docker compose -f "$compose" exec -T cache redis-cli -n "$redis_db" SET dza-isolated-owner "$marker" NX) != OK ]]; then
    echo 'Could not reserve the isolated Redis database.' >&2
    exit 1
fi
redis_reserved=1
docker compose -f "$compose" exec -T prosuna-database createdb -U prosuna "$marker"
db_created=1
docker compose -f "$compose" exec -T message-broker rabbitmqctl add_vhost "$marker"
vhost_created=1
docker compose -f "$compose" exec -T message-broker rabbitmqctl set_permissions -p "$marker" "$PROSUNA_RABBITMQ_USERNAME" '.*' '.*' '.*'

export PROSUNA_DB_DATABASE="$marker"
export PROSUNA_REDIS_DATABASE="$redis_db"
export SPRING_RABBITMQ_VIRTUAL_HOST="$marker"
export PROSUNA_SERVER_PORT=$((18081 + slot))
export PROSUNA_MANAGEMENT_SERVER_PORT=$((19091 + slot))
export PROSUNA_ENVIRONMENT="$marker"
export PROSUNA_STORAGE_LOCAL_ALLOWED_ROOTS="$run_dir/data"
export PROSUNA_ERROR_MAIL_POLICY=off
export PROSUNA_DB_MIN_IDLE=1
export PROSUNA_DB_MAX_POOL_SIZE=8
staff_email="$E2E_STAFF_USERNAME"
if [[ -z "$staff_email" ]]; then echo 'Configure the dedicated E2E staff account.' >&2; exit 1; fi
export PROSUNA_BOOTSTRAP_ADMIN_MAIL="$staff_email"

openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 2 -subj '/CN=localhost' \
    -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' -keyout "$run_dir/payment.key" -out "$run_dir/payment.crt" > "$report_dir/tls-setup.log" 2>&1
java_home=$(/usr/libexec/java_home 2>/dev/null || true)
if [[ -z "$java_home" ]]; then java_home=$(java -XshowSettings:properties -version 2>&1 | awk -F ' = ' '/java.home = / {print $2; exit}'); fi
cp "$java_home/lib/security/cacerts" "$run_dir/truststore"
keytool -importcert -noprompt -storepass changeit -keystore "$run_dir/truststore" -alias dza-payment -file "$run_dir/payment.crt" >> "$report_dir/tls-setup.log" 2>&1

export DZA_TRUSTSTORE="$run_dir/truststore"
cat > "$backend_control" <<'CONTROL'
#!/usr/bin/env bash
set -euo pipefail
pid_file="$DZA_ISOLATED_DIR/backend.pid"
stop() {
    if [[ ! -f "$pid_file" ]]; then return; fi
    pid=$(cat "$pid_file")
    if kill -0 "$pid" 2>/dev/null && ps -p "$pid" -o command= | grep -q -- "-Dprosuna.e2e.run=$DZA_MARKER"; then
        kill "$pid"
        for attempt in {1..30}; do
            if ! kill -0 "$pid" 2>/dev/null; then break; fi
            if [[ $(ps -p "$pid" -o stat=) == Z* ]]; then break; fi
            sleep 1
        done
        if kill -0 "$pid" 2>/dev/null && ps -p "$pid" -o command= | grep -q -- "-Dprosuna.e2e.run=$DZA_MARKER"; then kill -KILL "$pid"; fi
    fi
    rm -f "$pid_file"
}
start() {
    cd "$DZA_ISOLATED_DIR"
    nohup java --enable-native-access=ALL-UNNAMED -Dprosuna.e2e.run="$DZA_MARKER" \
        -Djavax.net.ssl.trustStore="$DZA_TRUSTSTORE" -Djavax.net.ssl.trustStorePassword=changeit \
        -cp "$DZA_CLASS_PATH" "$DZA_MAIN" >> "$DZA_BACKEND_LOG" 2>&1 < /dev/null &
    pid=$!
    echo "$pid" > "$pid_file"
    for attempt in {1..180}; do
        if ! kill -0 "$pid" 2>/dev/null; then echo 'Isolated backend exited. See backend.log.' >&2; exit 1; fi
        if curl -fsS --max-time 2 "http://127.0.0.1:$PROSUNA_SERVER_PORT/api/public/system/app-config.js" 2>/dev/null | grep -q "$DZA_MARKER"; then return; fi
        sleep 1
    done
    echo 'Isolated backend readiness timed out.' >&2
    exit 1
}
case "${1:-restart}" in
    start) start ;;
    stop) stop ;;
    crash)
        [[ -n "${PROSUNA_E2E_FAULT_DIR:-}" && "$PROSUNA_E2E_FAULT_DIR" == "$DZA_ISOLATED_DIR" ]]
        pid=$(cat "$pid_file")
        ps -p "$pid" -o command= | grep -q -- "-Dprosuna.e2e.run=$DZA_MARKER"
        kill -KILL "$pid"
        rm -f "$pid_file"
        ;;
    restart) stop; start ;;
    *) exit 2 ;;
esac
CONTROL
chmod +x "$backend_control"
bash "$backend_control" start

export PROSUNA_E2E_PROXY_PORT=$((19596 + slot))
export PROSUNA_E2E_ISOLATED_BACKEND_PORT="$PROSUNA_SERVER_PORT"
export PROSUNA_E2E_APPLICATION_PORT=9595
node "$repo/app/playwright/infrastructure/isolated-proxy.mjs" > "$report_dir/proxy.log" 2>&1 &
proxy_pid=$!
for attempt in {1..30}; do
    if curl -fsS --max-time 1 --noproxy '' -x "http://127.0.0.1:$PROSUNA_E2E_PROXY_PORT" 'http://localhost:9595/api/public/system/app-config.js' 2>/dev/null | grep -q "$marker"; then break; fi
    if [[ "$attempt" == 30 ]]; then echo 'Isolated proxy did not reach the test backend.' >&2; exit 1; fi
    sleep 1
done

export PROSUNA_E2E_RUN_LABEL="$label"
export PROSUNA_E2E_HTTP_PROXY="http://127.0.0.1:$PROSUNA_E2E_PROXY_PORT"
export PROSUNA_E2E_ATTACHMENT_STORAGE_ROOT="$run_dir/data/attachments"
export PROSUNA_E2E_DB_NAME="$marker"
export PROSUNA_E2E_ISOLATED_STORAGE_ENV="$marker"
export PROSUNA_E2E_RESTART_BACKEND_SCRIPT="$backend_control"
export PROSUNA_E2E_TLS_CERT="$run_dir/payment.crt"
export PROSUNA_E2E_TLS_KEY="$run_dir/payment.key"
cd "$repo/app"
npm run test:e2e:isolated -- "$suite/" "$@"
