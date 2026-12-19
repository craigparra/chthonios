# Build and run

How to build Chthonios, run it on your own machine, and test it. To try it without building, start with
[First run](first-run.md).

- [Build](#build)
- [Run](#run)
- [Run tests](#run-tests)
- [Generate Javadoc](#generate-javadoc)
- [Versions](#versions)

You need Java 25 or later, Maven 3.9 or later, and Git. Docker is needed only for the image and the IDE setup.

## Build

```bash
git clone https://github.com/craigparra/chthonios.git
cd chthonios

# Full build — compile, test, and install to your local Maven repository (~/.m2)
mvn install

# Or build without tests for a faster first run
mvn package -Dmaven.test.skip=true

# Build a single module and its dependencies
mvn install -pl api-cache -am
```

> Always pass `-am` (also-make) when building a single module. This ensures upstream
> dependencies (`core`, `core-api`, etc.) are built first.

### Set the version

Maven combines `revision`, `changelist` and `sha1` to form the project version.

```bash
# Default build produces 0.0.0-RC
mvn package

# Omit the RC suffix to produce 0.0.0
mvn package -Dchangelist= -Dsha1=

# Deploy version 1.0.0 to a configured Maven registry
mvn deploy -Drevision=1.0.0 -Dchangelist= -Dsha1=
```

## Run

Choose one of the following ways to run Chthonios at `http://localhost:8080`.

> **Development only.** These profiles include public credentials and enable Basic
> sign-in. Do not use them in production.

### Standalone from Docker Hub

With only Docker installed, run the [Chthonios image](https://hub.docker.com/r/chthonios/chthonios)
in `standalone` mode. No source build or Compose services are needed.

```bash
docker run --rm -p 127.0.0.1:8080:8080 \
  -e SPRING_PROFILES_ACTIVE=standalone chthonios/chthonios:latest
```

Press Ctrl+C to stop. The `--rm` option removes the container and its local data.

### Standalone from source

After building the project, run the all-in-one JAR. The default `standalone` profile
embeds LDAP, Hazelcast and H2, and handles messaging in the JVM. It creates the H2
databases under `~/.chthonios/data` on first start and reuses them across restarts.

```bash
java -jar deployment-all/target/deployment-all-*-exec.jar
```

### In-memory

Use `in-memory` for a clean start on every run. It uses the same embedded services
as `standalone` and discards the H2 databases when the JVM stops.

```bash
java -jar deployment-all/target/deployment-all-*-exec.jar --spring.profiles.active=in-memory
```

### IDE with Docker Compose

Use `ide-to-compose` to debug Chthonios on your machine while Docker runs its
dependencies. From the repository root, start the services and wait for them to be ready.

```bash
docker compose up -d postgres activemq hazelcast zookeeper ldap
```

On a fresh PostgreSQL volume, run the schema initializer once to create the
`datastore`, `iac`, `iam`, `inbox`, `notify` and `user` databases and their roles. Stop it after Flyway finishes.

```bash
java -jar db-schemas/target/db-schemas-*-exec.jar
```

In your IDE, run `org.chthonios.Application` from `deployment-all` with
`SPRING_PROFILES_ACTIVE=ide-to-compose`. The `compose` profile is for running
Chthonios itself inside the Compose network.

## Run tests

Tests use JUnit Jupiter 6.1.3 and embedded infrastructure, so you can run them without Docker.

```bash
# Run all tests
mvn verify

# Run tests for a single module
mvn test -pl api-iac -am

# Run a single test class
mvn test -pl bus-ldap -am -Dtest=LdapTest -Dsurefire.failIfNoSpecifiedTests=false

# Run a single test method
mvn test -pl bus-ldap -am -Dtest='LdapTest#testGetLdapResults_return_succeed' -Dsurefire.failIfNoSpecifiedTests=false
```

Tests automatically use the `in-memory` profile with these settings.

- **H2** in-memory database
- **Embedded Hazelcast** (from `core-test`)
- **Embedded ZooKeeper** (from `core-test`)
- **No ActiveMQ** — Camel routes use direct components in test

## Generate Javadoc

```bash
mvn javadoc:aggregate -Pjavadoc
# Open: target/reports/apidocs/index.html
```

## Versions

| Technology | Version |
|-----------|---------|
| Java | 25 |
| Spring Boot | 4.2.0 |
| Apache Camel | 4.24.0 |
| Apache ActiveMQ Artemis | 2.57.0 |
| Hazelcast | 5.7.0 |
| Apache ZooKeeper | 3.9.7 |
| PostgreSQL (Compose) | 17 |
| H2 (embedded) | 2.3.232 |
| Flyway | 10.12.0 |
| SpringDoc OpenAPI | 3.2.1 |
| JUnit Jupiter | 6.1.3 |
