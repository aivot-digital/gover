# Single-Server Prosuna Setup Example

This example shows one possible way to run Prosuna, Keycloak, PostgreSQL, Redis, RabbitMQ, ClamAV, Gotenberg, and Caddy on a single server.
Caddy terminates HTTPS and requests Let's Encrypt certificates automatically.

For an on-premises installation, the responsible system administrators must review and adapt this example to the actual infrastructure, security, availability, backup, and operating requirements. The included [Docker Compose configuration](./compose.yml) and [Caddyfile](./Caddyfile) are examples, not universal production installation instructions.

## 1. Prepare the Server

### Prerequisites

- Ubuntu 26.04 LTS or newer.
- Docker Engine with the Docker Compose plugin.

Before starting the stack, make sure that:

- The public DNS record for your Prosuna hostname points to this server.
- Ports `80` and `443` are reachable from the internet.
- No other service is already listening on ports `80` or `443`.
- You have SMTP credentials for outbound mail.

Use a real HTTPS hostname. Do not use `localhost` or an IP address for this setup.
Caddy defaults to an HSTS lifetime of one year for the Prosuna hostname. For a new
hostname that still needs HTTPS verification, set `PROSUNA_HSTS_POLICY=max-age=300`
in `.env` before first exposing it to browsers. After verifying the public
HTTPS endpoint, remove the override and run `docker compose up -d caddy` to
apply the one-year policy. Enable
`includeSubDomains` only after confirming that every affected subdomain supports
HTTPS. For an existing hostname, follow the [upgrade instructions](#preserve-the-existing-hsts-policy).

## 2. Create `.env`

Create a file named `.env` next to `compose.yml`.
Replace every example value before starting the stack.

```dotenv
# Public URL
PROSUNA_HOSTNAME=https://prosuna.example.org
PROSUNA_HOSTNAME_REGEX=prosuna\.example\.org

# Prosuna database and application secrets
PROSUNA_DB_PASSWORD=change-me
PROSUNA_SECRETS_KEY=change-me-with-at-least-32-characters
PROSUNA_CAPTCHA_KEY=change-me-with-at-least-32-characters
PROSUNA_KEYCLOAK_OIDC_BACKEND_CLIENT_SECRET=change-me-with-at-least-32-characters

# Mail
PROSUNA_SMTP_HOST=smtp.example.org
PROSUNA_SMTP_PORT=587
PROSUNA_SMTP_AUTH=true
PROSUNA_SMTP_TLS=true
PROSUNA_SMTP_USERNAME=prosuna@example.org
PROSUNA_SMTP_PASSWORD=change-me
PROSUNA_FROM_MAIL=prosuna@example.org
PROSUNA_REPORT_MAIL=admin@example.org

# Initial Prosuna administrator
PROSUNA_BOOTSTRAP_ADMIN_MAIL=admin@example.org

# Keycloak
KEYCLOAK_DB_PASSWORD=change-me
KEYCLOAK_BOOTSTRAP_ADMIN_USERNAME=bootstrap-admin
KEYCLOAK_BOOTSTRAP_ADMIN_PASSWORD=Change-me-with-12-characters1!
KEYCLOAK_ADMIN_EMAIL=admin@example.org
KEYCLOAK_ADMIN_USERNAME=admin
KEYCLOAK_ADMIN_PASSWORD=Change-me-with-12-characters1!
KEYCLOAK_DEPLOYMENT_CLIENT_SECRET=change-me-with-at-least-32-characters

# RabbitMQ
RABBITMQ_PASSWORD=change-me
```

`PROSUNA_HOSTNAME` is the full public URL including `https://`, without a trailing slash.
`PROSUNA_HOSTNAME_REGEX` is the same hostname escaped for a regular expression, without the protocol.
Escape each dot with a single backslash. Docker Compose keeps backslashes in unquoted values, so `prosuna\\.example\\.org` would not match the hostname.

Generate strong secrets, for example:

```bash
openssl rand -hex 32
```

### Keycloak Password Policy

Keycloak user passwords, including staff user passwords, must be at least 12 characters long and contain at least one uppercase letter, one lowercase letter, one digit, and one special character.
They must not match the username or e-mail address, must not contain the username, and must not appear in the `100k_passwords.txt` password blacklist.

## 3. Start the Stack

Run the commands from this directory so Docker Compose loads the `.env` file:

```bash
cd examples/server
docker compose config --quiet
docker compose up -d
```

First startup can take several minutes while PostgreSQL initializes, Keycloak starts, Caddy requests certificates, and `keycloak_setup` creates the required realms and clients.

Check the startup logs with:

```bash
docker compose logs -f caddy keycloak keycloak_setup prosuna_api
```

### Error mails

Backend errors are mailed to the addresses in `PROSUNA_REPORT_MAIL`. Set the optional
`PROSUNA_ERROR_MAIL_POLICY` to choose when:

- `fallback` (default): only when `PROSUNA_SENTRY_SERVER` is not set on the API container
- `always`: also when Sentry is active
- `off`: never

Any other value stops the start. The mails contain exception types, stack frames and the
route template, but no log or exception messages. Look those up in the API log.

### Allowed upload formats

Set these variables on the `prosuna_api` container to change which files can be uploaded in
forms, tasks, interventions, when starting a process manually and through webhooks:

- `PROSUNA_FILE_EXTENSIONS`: comma-separated file extensions
- `PROSUNA_CONTENT_TYPES`: comma-separated content types

A custom list replaces the default list completely, so it does not receive formats that a later
version adds to the defaults. The defaults are in
[`application.yml`](../../backend/src/main/resources/application.yml). A format needs its
extension and at least one of its content types.

For the default formats, the extension, the reported content type and the file content must also
match. If a browser reports `application/octet-stream`, the content decides. The content of CSV,
TXT and Markdown files and of password-protected DOCX, XLSX and PPTX files does not prove the
format, so these uploads are rejected unless `application/octet-stream` is on your list.

Formats that you add yourself are only checked against the two lists. Browsers often report
`application/octet-stream` for them, so they may need this entry.

Files in "Dateien und Medien" and FIT-Connect submissions are not limited by these lists. In
"Dateien und Medien", the content must still match the extension of a default format. FIT-Connect
attachments that do not match are imported and named in the process history.

### Client addresses behind further proxies

Prosuna limits how many confirmation codes for e-mail identities can be requested from one
client address. It reads this address from the end of `X-Forwarded-For` and skips proxies
with private addresses, so entries that a client sends itself are ignored. This stack needs
no further configuration.

If requests also pass a proxy with a public address, for example an external load balancer,
set the optional `PROSUNA_TRUSTED_PROXIES` to its addresses as comma-separated CIDR ranges,
such as `192.0.2.10/32`. Otherwise everyone behind that proxy shares one limit. For a proxy
in front of Caddy, also set `trusted_proxies` in the Caddyfile, because Caddy otherwise
replaces the header with the address of that proxy.

The first trusted proxy that receives a request must discard all forwarding headers sent by the
client, such as `X-Forwarded-For`, and start the chain with the address of the connection.
Otherwise a client with a private address, which looks like a trusted proxy, can claim any other
address. The captcha limit and the audit log also rely on this, because they use the first entry
of the header. Caddy does this by default as long as it is the first proxy. In custom ingress
setups, configure the outermost proxy accordingly.

### HTTP calls from processes

Process authors choose the targets of the HTTP process element and of the Low-Code `http`
helper. For these calls, the API blocks loopback, link-local (including cloud metadata) and
other special-purpose addresses, also as redirect targets. Private networks stay reachable,
because specialist systems often run there. Set these optional variables on the API container
to adjust this:

- `PROSUNA_HTTP_BLOCKED_ADDRESSES`: comma-separated IP addresses or CIDR ranges to block as well
- `PROSUNA_HTTP_ALLOWED_ADDRESSES`: addresses or ranges to allow although they are blocked by default
- `PROSUNA_HTTP_MAX_RESPONSE_SIZE` (default `10MB`): largest response the process element reads
  unless it stores the response as a file

Blocked addresses win over allowed ones. Calls that Prosuna makes itself, for example to
Keycloak or Gotenberg, are not affected.

In this example, the Prosuna database, Redis, RabbitMQ, ClamAV, Gotenberg, Keycloak and Caddy
share Docker networks with the API container. Docker assigns these networks private addresses,
so processes can reach the services. Add the subnets, shown by `docker network inspect`, to
`PROSUNA_HTTP_BLOCKED_ADDRESSES`.

Treat the filter as an additional safeguard, not as a network boundary. It resolves the host
name separately from the connection, so a DNS server that changes its answer in between can
still lead to a blocked address. Therefore also enforce these restrictions at the network layer:

- Limit outbound connections of the API container to the systems it needs.
- Deny cloud metadata services, management networks and internal systems that processes must
  not reach.

Internal systems that stay reachable must require authentication instead of trusting the
network the request comes from.

### Optional CSP reporting

Use API and web images that include CSP reporting. Set `PROSUNA_CSP_REPORTING_ENABLED=true`
for a staging deployment to add `report-to` and the `report-uri` fallback to the
existing report-only policy on both application entry documents. The browser sends
both formats to the same-origin `POST /api/public/csp-reports/` endpoint.

Start with `PROSUNA_CSP_REPORTING_SENTRY_URL` unset. Check
`prosuna_csp_reports_total` on the internal Prometheus endpoint after exercising an
ordinary staging page with a test resource outside the candidate policy. The receiver
counts valid reports by surface, directive and disposition. It limits request rate
and concurrency per API replica. Legacy requests are capped at 32 KiB and Reporting
API batches at 128 KiB. Requests above the applicable size limit receive HTTP 413.
Monitor `prosuna_csp_requests_rejected_total{reason="body_limit"}` by format for these
requests. In an accepted Reporting API batch, the receiver processes the first
20 CSP entries. Monitor `prosuna_csp_reports_dropped_total{reason="batch_limit"}` for
additional CSP entries skipped by that limit.

After checking the staging reports with synthetic data, set
`PROSUNA_CSP_REPORTING_SENTRY_URL` on the API container to the HTTPS Security Headers
endpoint from the intended Sentry project. The receiver sends a new report with a
static route template in both document URL fields. It omits arbitrary resource hosts,
URL parameters, samples, referrers, source file paths and the original policy. It keeps
the origins of supported Prosuna integrations for diagnosis. Reports originating from
recognized browser extension schemes are filtered locally.

Use `prosuna_csp_forwarding_total` to monitor the outcome of delivery attempts. In
staging, confirm that both document URL fields in Sentry contain route templates and
that routine application flows still work. Configure noise filters and spike alerts
in the intended Sentry project. Set `PROSUNA_CSP_REPORTING_ENABLED=false` to disable
both the receiving route and the browser reporting headers.

## 4. Access Prosuna

After startup, use these URLs:

- Prosuna staff app: `${PROSUNA_HOSTNAME}/staff`
- Keycloak admin console: `${PROSUNA_HOSTNAME}/idp/admin/`

Sign in to the Keycloak admin console with `KEYCLOAK_ADMIN_USERNAME` and `KEYCLOAK_ADMIN_PASSWORD`.
The `KEYCLOAK_BOOTSTRAP_ADMIN_*` account is only used to bootstrap Keycloak.

## 5. Create the First Prosuna Admin

Prosuna staff users are managed in the Keycloak `staff` realm.
The Keycloak admin account is not automatically a Prosuna administrator.

To create the initial Prosuna administrator:

1. Open the Keycloak admin console.
2. Switch to the `staff` realm.
3. Create a new user.
4. Set the user's e-mail address to `PROSUNA_BOOTSTRAP_ADMIN_MAIL`.
5. Set a password on the user's "Credentials" tab.
6. Disable "Temporary" if the password should not expire after first login.
7. Log into `${PROSUNA_HOSTNAME}/staff` with that staff user.

When this user logs into Prosuna for the first time, Prosuna imports the user.
If no active Prosuna user holds the configured system role with the highest permission level and the e-mail address matches `PROSUNA_BOOTSTRAP_ADMIN_MAIL`, the user receives that role.
The role defaults to `Superadministrator:in` and can later be changed under the general application settings.

## 6. Backups

Back up these Docker volumes regularly:

- `prosuna_database_data`
- `keycloak_database_data`
- `prosuna_data`
- `caddy_data`
- `caddy_config`

The database volumes and `prosuna_data` are the critical application data.
`caddy_data` contains the TLS certificates and ACME account data.
RabbitMQ needs no backup: Prosuna stores pending background work in the database and publishes it again when the message broker starts empty.

**Attention:** Make sure to stop the stack before backing up the volumes to avoid data corruption:

```bash
docker compose down
```

## 7. Updates

All images are pinned to specific versions, so `docker compose pull` only fetches new versions after you take the image versions of the current example configuration into your `compose.yml`.

### Preserve the existing HSTS policy

Before switching to a Caddyfile that sets its own HSTS policy, check the header
already served at the public HTTPS endpoint, including a Keycloak realm response
under `/idp`. If the host already sends HSTS, set `PROSUNA_HSTS_POLICY` in `.env`
to the full existing header value before applying the new configuration. Include
`includeSubDomains` if it was already set. For example, a realm using the
standard Keycloak policy may already serve the following value:

```dotenv
PROSUNA_HSTS_POLICY='max-age=31536000; includeSubDomains'
```

After updating, check that Prosuna and Keycloak HTTPS responses each carry exactly
one HSTS header with the intended value.

To check the example policy in isolation, run the regression test from the
repository root. Each test uses a disposable container with no published ports.

```sh
(
  set -e
  for policy in default empty test existing; do
    docker run --rm --network none \
      --mount "type=bind,src=$PWD/examples/server/Caddyfile,dst=/etc/caddy/Caddyfile,readonly" \
      --mount "type=bind,src=$PWD/examples/server/test-caddy-hsts.sh,dst=/test-caddy-hsts.sh,readonly" \
      --entrypoint sh caddy:2.11.9-alpine /test-caddy-hsts.sh "$policy"
  done
)
```

### Keycloak deployment client

Since Keycloak 26.8.2, the Admin REST API only accepts tokens with the `kc-admin-api` client scope.
Keycloak creates this scope during the update, but stacks set up with an older version lack it on the deployment client, so `keycloak_setup` fails with `401 Unauthorized` after the first update to 26.8.2 or later.
Log into the Keycloak Admin Console of the `master` realm, open Clients → `deployment` → Client scopes → Add client scope, and add `kc-admin-api` as `Default`.
`keycloak_setup` restarts after failures and completes once the scope is assigned.

### Update the stack

Finish the Keycloak setup before updating the backend.
The backend only accepts staff access tokens that name the frontend client as audience, and `keycloak_setup` creates the audience mapper for it.
Without this mapper, every staff request is rejected with `401 Unauthorized`.

Back up the volumes first, then update Keycloak and run its setup:

```bash
docker compose pull
docker compose up -d keycloak_setup
docker compose logs -f keycloak_setup
```

Continue only after `keycloak_setup` has completed successfully, then update the remaining services:

```bash
docker compose up -d
docker compose logs -f prosuna_api
```

Afterwards, log in as a staff user to confirm that the update works.
Staff sessions that were active during the update can be rejected until their previous access token expires, which takes up to 5 minutes with the default realm settings.
