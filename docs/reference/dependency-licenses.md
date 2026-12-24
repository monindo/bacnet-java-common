# Dependency licences

## Runtime

bacnet-java-common: none. The module requires only `java.base`; the enforcer rule `bannedDependencies` fails the build
if a compile, runtime, provided or system dependency appears. Its published SBOM (`target/bom.json`) lists no
components.

bacnet-java-client and bacnet-java-server: bacnet-java-common only (AGPL-3.0-only, same project), allowed by name in
their enforcer rule.

## Test scope (not distributed)

| Library | Version | Licence |
|---|---|---|
| JUnit Jupiter (and platform) | 6.0.3 | EPL-2.0 |
| AssertJ | 3.27.7 | Apache-2.0 |
| jqwik | 1.9.2 | EPL-2.0 |

Transitive test libraries (opentest4j, apiguardian, byte-buddy, jspecify, junit-platform-*) are listed in
`target/bom-test.json`. bacnet-java-client and bacnet-java-server also use the bacnet-java-common test-jar, and
bacnet-java-server the bacnet-java-client jar, in test scope (same project and licence).

### bacnet-java-client, profile `interop` only

| Library | Version | Licence |
|---|---|---|
| Testcontainers | 2.0.5 | MIT |
| docker-java-api, docker-java-transport-zerodep (via Testcontainers) | 3.7.1 | Apache-2.0 |
| duct-tape (via Testcontainers) | 1.0.8 | MIT |
| commons-compress (via Testcontainers) | 1.28.0 | Apache-2.0 |
| slf4j-api (via Testcontainers, no binding) | 1.7.36 | MIT |

The servers the suite runs (sme-bacnet-sim MIT; bacnet-stack GPL-2.0-or-later with the GCC exception) are run in
containers, never linked or distributed.

## Build plugins

maven-enforcer 3.6.3, maven-compiler 3.15.0, maven-surefire 3.5.6, maven-jar 3.5.1, maven-resources 3.5.0,
maven-install 3.1.4, maven-clean 3.5.0, maven-site 3.22.0, maven-deploy 3.2.0, jacoco 0.8.15, cyclonedx 2.9.2,
spotbugs-maven 4.10.5.0 (SpotBugs 4.10.5, FindSecBugs 1.14.0), exec 3.6.4 (security-scan profile only), maven-failsafe 3.5.6 (bacnet-java-client interop profile only). All Apache-2.0
or EPL/LGPL build tools; none is shipped.
