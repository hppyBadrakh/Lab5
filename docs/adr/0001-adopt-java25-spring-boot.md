# ADR-0001: Adopt Java 25 Spring Boot

## Status

Accepted (2026-12-07). Written after the fact. The decision was made in two steps that were never recorded:

- 2026-11-01 (Week 7, commit `ccb4ff1`): Spring Boot 3.5 was added on Java 21, the version the project started with.
- 2026-11-22 (Week 10, commit `5fee73f`): the build moved from Java 21 to Java 25 when the Order Service was extracted.

This ADR records the result as it stands and changes nothing in the code.

## Context

The Order Service needs:

- a language with immutable data types, so value objects (`Money`, `Sku`, `OrderId`) are cheap to write and cannot be changed after creation;
- an HTTP stack with validation, RFC 7807 errors and generated OpenAPI documentation;
- a resilience library for the payment gateway call, and a way to test architecture rules automatically;
- long-term support, because the service is meant to outlive the course, and the course team works in Java.

The team is one developer who already knows Java and Spring. The course labs and their reference solutions use Java and Maven.

## Decision

- **Java 25 LTS** (Eclipse Temurin), built with the Maven wrapper. Records are used for every value object, command and DTO, arrow-form `switch` for status handling, and recent APIs such as `List.getFirst()` where they help.
- **Spring Boot 3.5** (currently 3.5.16) for the web layer (Spring MVC on Tomcat), Bean Validation, Actuator and dependency injection, but **only outside the domain** (ADR-0006).
- Supporting libraries: **springdoc-openapi 2.8** for `/v3/api-docs` and `/swagger-ui.html`, **Resilience4j 2.3** for the circuit breaker, bulkhead and rate limiter (ADR-0008), and **ArchUnit 1.4** for fitness functions.
- The compiler runs with `-Xlint:all` and `failOnWarning`, so deprecated APIs and unchecked code fail the build.

## Consequences

Benefits:

- Value objects are one-line records with a validating constructor, so the domain stays small and readable.
- Spring Boot gives validation, error handling, OpenAPI, health checks and metrics with almost no glue code.
- Java 25 is an LTS release with support for years, and virtual threads are available when we want them (rejected for now in ADR-0008, worth adopting later together with the bulkhead).

Operational costs (measured on 2026-12-07, Intel i7-11800H, Windows 11, Temurin 25.0.4, three runs of `java -jar`, in-memory storage):

1. **Memory footprint.** About **300 MB resident memory** when idle (297 to 302 MB), before any order is stored. A container needs at least 512 MB to run it safely, which costs more per replica than a Go or Node service of the same size.
2. **Slow start-up.** **8.4 to 9.0 s** until "Started OrderApplication" (9.2 to 9.9 s for the whole process). A new replica cannot take traffic during that time, so scaling out during a sudden surge is slow, and the first requests on a cold JVM are slower still: 38 payments were deferred in the first second after start-up in scenario S1.
3. **Upgrade treadmill.** Spring Boot 3.5 has a shorter support window than Java 25, so a move to Spring Boot 4 must be planned within the life of the service. The `failOnWarning` setting will turn every deprecation in that upgrade into a build failure, on purpose.
4. **Framework knowledge needed.** AOP proxies decide whether `@CircuitBreaker` runs at all (a call from inside the same class silently skips it), and auto-configuration hides where beans come from.

## Rejected Alternatives

- **Stay on Java 21 LTS.** The project started on 21, and the course handout example uses it. We moved to 25 in Week 10 because it is also LTS with a longer support window and every dependency already supported it. The cost was a JDK change on the laptop and in CI.
- **Quarkus or Micronaut.** Faster start-up and lower memory (the two costs above), especially as a native image. But the course material, Resilience4j's Spring starter and springdoc are all Spring-based, and a solo developer would learn a second framework instead of the architecture.
- **Kotlin with Spring Boot.** Data classes are as compact as records, but the course reviews Java code, and mixing languages would make every ArchUnit rule and lab example harder to compare.
- **Node.js (Express or NestJS).** Lower memory and fast start-up, but no `BigDecimal`-style decimal type in the standard library for money, and no ArchUnit equivalent as mature for dependency rules.
