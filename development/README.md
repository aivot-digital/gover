# Prosuna Development Setup

## 1 Prerequisites

* Java JDK 25
* Docker v27.3.1+ and Docker Compose v2.29.7+
* Apache Maven v3.9.9+
* Node.js v26.15.1+
* Git v2.46.2+

## 2 Setting up a development environment

The following setup instructions are primarily designed for development installations on Unix-like systems such as
Linux or macOS.
Running the development setup on Windows is possible but may require additional steps, especially for setting up the
environment variables.
We recommend using the Windows Subsystem for Linux (WSL) for a better development experience.

The project contains the following modules and directories:

* `./`: The project root
* `./app`: The frontend application for both staff and customers
* `./backend/src`: The source code of the Spring Boot backend application
* `./backend/mails`: The module that contains the mail templates
* `./development`: The module that contains the development setup
  * `./development/compose.yml`: The docker compose file for all local development services
  * `./development/prosuna.env`: An environment file containing the environment variables for the Prosuna application
  * `./development/examples`: A directory with example datasets to populate the local database with
* `./default-assets`: The directory that contains the default assets for the Prosuna service, such as default templates
  for PDFs
* `./container`: The directory contains additional files for the container image

### 2.1 Getting started

For working on this project, you need to set up a local development environment.
The following steps will guide you through the process of setting up the development environment for the Prosuna service:

1. Clone this repository with

   ```bash
   git clone https://github.com/aivot-digital/gover.git ./prosuna
   ```

2. Change into the `prosuna` repository directory

   ```bash
   cd prosuna
   ```

After cloning the repository and changing into the project directory, you can follow the steps below to set up the development environment and start working on the project.
Run all commands below from the repository root (`prosuna/`), including commands in additional terminals.
Make sure to follow the steps in the given order, as some steps depend on the successful completion of previous steps.

### 2.2 Start the development services

Prosuna needs several dependent services to run locally for development, such as a database and a Keycloak instance for
authentication.
You can run these services with docker compose, which will pull the necessary images and start the containers for you.

```bash
docker compose -f ./development/compose.yml up -d
```

This command will spin up all necessary services in detached mode, allowing you to continue working in your terminal.

**Service Setup:**

The docker compose file includes the following services:

* `prosuna-database`: A PostgreSQL database for storing the Prosuna application data
* `antivirus`: A ClamAV antivirus service for scanning uploaded files for viruses
* `cache`: A Redis instance for caching and session management
* `pdf-printer`: A Gotenberg instance for converting documents to PDF format
* `s3-object-storage`: A SeaweedFS instance for storing uploaded files, which creates the necessary bucket on startup
* `smtp`: A Mailpit instance for capturing outgoing emails from the application and providing a web interface to view
  them
* `keycloak-database`: A PostgreSQL database for storing the keycloak application data
* `keycloak`: A Keycloak instance for handling authentication and authorization
* `keycloak-setup`: A helper service for setting up the Keycloak instance with the necessary realms, clients, and users
* `message-broker`: A RabbitMQ instance for handling asynchronous tasks in the application
* `reverse-proxy`: A Caddy instance for reverse proxying the running services all under a single domain `http://localhost:9595`

You can find more information about accessing the services in section 3 below.

**Checking the service status:**

After running the above command, you can check the status of the services with the following command:

```bash
docker compose -f ./development/compose.yml ps
```

The service for setting up the Keycloak instance may take a few minutes to complete.
It will stop automatically after it has completed its setup.
You can check its logs to see when it has completed its setup with the following command:

```bash
docker compose -f ./development/compose.yml logs -f keycloak-setup 
```

**Upgrading from PostgreSQL 16:**

The databases run on PostgreSQL 18 and use the volumes `prosuna_database_data` and `keycloak_database_data`.
PostgreSQL 18 cannot open the data of the former PostgreSQL 16 volumes `prosuna_pg_data` and `keycloak_pg_data`, so the
services start with empty databases.
To keep existing data, dump it with a PostgreSQL 16 container from the old volumes and restore it into the new databases.
The old volumes and the former MinIO volume `minio_data` are not used anymore and can be removed afterwards:

```bash
docker volume rm prosuna_dev_environment_prosuna_pg_data prosuna_dev_environment_keycloak_pg_data prosuna_dev_environment_minio_data
```

### 2.3 Compile the mail templates

The backend application uses mail templates for sending emails to users.
These templates are located in the `./backend/mails` module and need to be compiled before starting the backend application.
To compile the mail templates, you need to have Node.js and npm installed on your machine.

```bash
npm ci --prefix ./backend/mails
npm run build:dev --prefix ./backend/mails
```

### 2.4 Start the backend application

The backend application is a Spring Boot application that serves as the API for the Prosuna service.
To start the backend application, you need to have Java JDK 25 and Apache Maven installed on your machine.
The following commands work in Linux, macOS terminal shells, and Windows WSL:

```bash
set -a
. ./development/prosuna.env
set +a
mvn --file ./backend/pom.xml spring-boot:run
```

These commands load the environment variables from `./development/prosuna.env` into your current shell session and then start the Spring Boot application.

### 2.5 Start the frontend applications

The frontend consists of two separate React applications for staff and customers, which are located in the `./app`
module.
To start the frontend applications, you need to have Node.js and npm installed on your machine.

```bash
npm install --prefix ./app
```

For starting the staff frontend application, run:

```bash
npm run --prefix ./app start:staff
```

For starting the customer frontend application, run:

```bash
npm run --prefix ./app start:customer
```

After the frontends are started, you can access the staff application at [http://localhost:9595/staff](http://localhost:9595/staff) and the customer application at [http://localhost:9595/](http://localhost:9595/).

## 3 Accessing the services

### 3.1 Prosuna Database (PostgreSQL)

The Prosuna Database exposes its port `5432` to the host machine.
You can connect to the database with the following credentials:

| Parameter | Value       |
|-----------|-------------|
| Host      | `localhost` |
| Port      | `5432`      |
| Database  | `prosuna`   |
| Username  | `prosuna`   |
| Password  | `prosuna`   |

You can find these credentials in the `./development/compose.yml` file under `services.prosuna-database.environment`.

### 3.2 S3 Object Storage (SeaweedFS)

SeaweedFS exposes two ports to the host machine.

* Port `9000` is for accessing the S3 API.
* Port `9001` is for accessing the SeaweedFS Admin UI.

You can access the SeaweedFS Admin UI at [http://localhost:9001](http://localhost:9001) with the following credentials:

| Parameter | Value           |
|-----------|-----------------|
| Username  | `admin`         |
| Password  | `adminpassword` |

You can find these credentials in the `./development/compose.yml` file under `services.s3-object-storage.command`.

SeaweedFS automatically creates a bucket named `prosuna` for storing the uploaded files on startup.
You can use the following Access Key and Secret Key to access the S3 API:

| Parameter  | Value              |
|------------|--------------------|
| Access Key | `super-access-key` |
| Secret Key | `super-secret-key` |

You can find these credentials in the `./development/compose.yml` file under `services.s3-object-storage.environment`.

### 3.3 SMTP (Mailpit)

The Mailpit service exposes its SMTP port `2025` to the host machine.
Port `9025` is exposed to the host machine for accessing the Mailpit web interface.
You can access the Mailpit web interface at [http://localhost:9025](http://localhost:9025) to view the captured emails sent by the application.
No authentication is required to access the Mailpit web interface or the SMTP port.

### 3.4 Keycloak Database (PostgreSQL)

The Keycloak Database exposes its port `5433` to the host machine.
You can connect to the database with the following credentials:

| Parameter | Value       |
|-----------|-------------|
| Host      | `localhost` |
| Port      | `5433`      |
| Database  | `keycloak`  |
| Username  | `keycloak`  |
| Password  | `keycloak`  |

You can find these credentials in the `./development/compose.yml` file under `services.keycloak-database.environment`.

### 3.5 Keycloak

The Keycloak service is proxied by the Caddy service and can be accessed at [http://localhost:9595/idp](http://localhost:9595/idp).
The Keycloak Setup Helper automatically configures the Keycloak instance with all necessary realms, clients, and users.

Keycloak is initialized with a **Bootstrap Admin** user.
This user is used by the Keycloak Setup Helper to configure the Keycloak instance.
After the successful setup, the **Bootstrap Admin** user is disabled and cannot be used to log in anymore.

For future configurations of the Keycloak instance, a deployment client is created.
This client can be used to configure Keycloak via the Keycloak Admin REST API, for example with the **Keycloak Admin CLI**.
You can find the credentials for the deployment client in the `./development/compose.yml` file under `services.keycloak-setup.environment`.

During the setup a new user with the username `superuser` and the e-mail `mail@example.com` is created.
You can use this user to log in to the Keycloak admin console and manage the Keycloak instance.

| Parameter | Value                           |
|-----------|---------------------------------|
| Username  | `superuser`                     |
| E-mail    | `mail@example.com`              |
| Password  | `My-Super-Secret-Password-No.1` |

You can find these credentials in the `./development/compose.yml` file under `services.keycloak-setup.environment`.

On your first login, you will be prompted to change the password for the `superuser` account.
Additionally, you need to set up an OTP for the account, as it is required by the security settings of the Keycloak instance.
Please follow the instructions in the Keycloak admin console to complete the setup of the `superuser` account.
Make sure to save the new password and the OTP secret in a secure place, as you will need them to log in to the Keycloak admin console in the future.

**Important distinction:**

* `superuser` is a Keycloak administration user.
* `superuser` is used for the Keycloak admin console only. It is not automatically a Prosuna administrator.
* Prosuna authenticates its own users against the Keycloak realm configured by `PROSUNA_KEYCLOAK_OIDC_REALM`.
* In the default development setup, `PROSUNA_KEYCLOAK_OIDC_REALM` is set to `staff`.
* Because of this, only users from the `staff` realm can log into the Prosuna staff app directly and be imported as Prosuna users.
* The Prosuna bootstrap administrator is therefore a Prosuna application user from the `staff` realm, not a special Keycloak admin-console account.
* The `customer` realm is used for customer identity provider integration and is not used for direct Prosuna staff login.
* A user is promoted to the configured Prosuna system role with the highest permission level only when all of the following are true:
  * the user is imported into Prosuna by user synchronization or by logging into Prosuna
  * the user comes from the `staff` realm
  * the user's e-mail address matches `PROSUNA_BOOTSTRAP_ADMIN_MAIL`
  * no active Prosuna user holds that system role
* The role with the highest permission level defaults to `Superadministrator:in` and can be changed under the general application settings.
* In the default development setup, these values are different:
  * the Keycloak admin user `superuser` has the e-mail `mail@example.com`
  * `PROSUNA_BOOTSTRAP_ADMIN_MAIL` in `./development/prosuna.env` is set to `admin@example.com`

Because of this, the default Keycloak user `superuser` does not become the bootstrap Prosuna administrator.

The Keycloak Setup Helper creates the following realms:

* `staff`: This realm is for the staff users of the Prosuna service.
* `customer`: This realm is for the integration of customer identity providers such as the **BundID** or **Mein Unternehmenskonto**.

#### 3.5.1 Creating a Staff User

To create a new staff user, log into your Keycloak admin console with the `superuser` account and navigate to the `staff` realm.
Then, go to the "Users" section and click on "Add user".
Fill in the required fields such as username and email, and click "Save".
After saving the user, go to the "Credentials" tab and set a password for the user.
Make sure to disable the "Temporary" option, so the password does not expire after the first login.
The user is now available for logging into the staff frontend application.

If this staff user should receive Prosuna's system role with the highest permission level, set the user's e-mail address to the value of `PROSUNA_BOOTSTRAP_ADMIN_MAIL` before the user logs into Prosuna for the first time.
In the default development setup, that means using the e-mail address `admin@example.com`, or changing `PROSUNA_BOOTSTRAP_ADMIN_MAIL` in `./development/prosuna.env` before the first import/login.

**Bootstrap Prosuna Admin User:**

When Keycloak users are synced into Prosuna, or when a user logs into Prosuna and is imported on demand, Prosuna checks whether that user should receive the system role with the highest permission level.
Prosuna does this by comparing the imported user's e-mail address with the environment variable `PROSUNA_BOOTSTRAP_ADMIN_MAIL` in `./development/prosuna.env`.
If the e-mail address matches and no active Prosuna user holds the configured role, that user receives it. The role defaults to `Superadministrator:in`.

### 3.6 Message Broker (RabbitMQ)

The RabbitMQ service exposes port `5672` to the host machine for AMQP connections.
The RabbitMQ management web interface is exposed on port `15672`.
You can access the RabbitMQ management web interface at [http://localhost:15672](http://localhost:15672) with the following credentials:

| Parameter | Value           |
|-----------|-----------------|
| Host      | `localhost`     |
| Port      | `15672`         |
| Username  | `admin`         |
| Password  | `adminpassword` |

You can find these credentials in the `./development/compose.yml` file under `services.message-broker.environment`.

RabbitMQ holds no state that Prosuna depends on. Pending background work is stored in the database, and Prosuna publishes it again when the broker starts empty, so the `rabbitmq_data` volume can be removed at any time.

Earlier builds of the 5.0 development line kept pending work only in the queues `do-work-on-instance-queue`, `resume-work-on-instance-queue`, and `process-task-deadline-continuation-queue`, and code list requests only as messages in `do-work-on-code-list-queue`.
These messages are not converted.
Before switching an environment that ran such a build to this version, stop starting new work and wait until these queues are empty, or recreate the environment.
Afterwards, the three process queues are no longer used and can be deleted in the management web interface.

## 4 Development

Changes to the app will be hot-reloaded automatically.
Changes to the `backend/mails` module require a rebuild by running `npm run build:dev --prefix ./backend/mails` again from the repository root.
Changes to the backend require a restart of the Prosuna application.

The [Playwright guide](../app/playwright/README.md) covers isolated browser integration tests and local
end-to-end tests. Only the latter require a running development or QA installation.

## 5 View API Documentation

You can view the API documentation for the backend application at [http://localhost:9595/api/public/docs/swagger.html](http://localhost:9595/api/public/docs/swagger.html) after starting the backend application.

## 6 Testing Workflows Locally

### 6.1 Linting GitHub Actions workflows

You can use [https://github.com/rhysd/actionlint](actionlint) to lint GitHub Actions workflows locally.
Make sure to have download the release and have it available in your PATH before using `actionlint`.

You can download the binary for your platform from the releases page: <https://github.com/rhysd/actionlint/releases>.

You can lint the workflows with the following command:

```bash
actionlint
```

### 6.2 Using act to run GitHub Actions workflows locally

You can use [https://github.com/nektos/act](act) to run GitHub Actions workflows locally.
Make sure to have Docker installed and running on your machine before using `act`.

You can download the binary for your platform from the releases page: <https://nektosact.com/installation/index.html#manual-download-of-prebuilt-executable>.
More information about using `act` can be found in the official documentation: <https://nektosact.com/usage/index.html>.

In the folder `./development/workflow-test-payloads` are example payloads for the GitHub Actions workflows.

You can trigger them via:

```bash
/path/to/the/binary/act pull_request \
  --rm --quiet \
  --env TZ=Europe/Berlin \
  --platform ubuntu-24.04=catthehacker/ubuntu:act-22.04 \
  --eventpath ./development/workflow-test-payloads/alpha_pull_request.json \
  --workflows ./.github/workflows/build-alpha.yml
```

The `--platform` flag overrides the mapping of the missing `ubuntu-24.04` image to a custom image that is compatible with the workflow.
The `--eventpath` flag specifies the event payload to use for the workflow run.

### 6.3 Reproducing individual CI checks

From `app/`, run `npm ci` and then `npm test` for the whole Vitest suite. To reproduce a single CI shard,
run `npm test -- --shard=1/2` or `npm test -- --shard=2/2`. The two shards run in parallel with the
[asset checks](FRONTEND_ASSETS.md#verification-and-diagnosis) and the job that runs `npm run typecheck`
and `npm run test:editor-drafts:browser`. The latter uses headless Chrome with a temporary profile.
Set `CHROME_BIN` if Chrome is outside its default location. No application server is needed.

The parallel [Playwright job](../app/playwright/README.md#browser-integration) runs
`npm run test:playwright:typecheck` and `npm run test:integration` with Chromium.
Both E2E suites run locally and require a separate installation.

For the backend, compile the mail templates as described in section 2.3. To include PostgreSQL tests,
use a PostgreSQL 18 server where the test user can create databases. Each test database is dropped
after use. With the development database running, you can run the full suite from `backend/`.

```bash
PROSUNA_TEST_DB_URL=jdbc:postgresql://localhost:5432/prosuna \
PROSUNA_TEST_DB_USERNAME=prosuna \
PROSUNA_TEST_DB_PASSWORD=prosuna \
mvn --batch-mode test
```

Without `PROSUNA_TEST_DB_URL`, local runs skip PostgreSQL tests. CI requires the database.
