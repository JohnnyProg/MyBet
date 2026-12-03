# syntax=docker/dockerfile:1
# One image recipe for every Spring Boot service; pick the module with --build-arg MODULE=<name>,
# e.g.  docker build --build-arg MODULE=bet-service -t betstream/bet-service .
# docker-compose.yml builds odds-feed, bet-service, wallet-service and settlement-service from it.

# ---- Build: compile the module (and common-events) with the Maven Wrapper ---------------------
FROM eclipse-temurin:21-jdk AS build
ARG MODULE
RUN test -n "${MODULE}" || (echo "--build-arg MODULE=<service> is required" >&2 && exit 1)
# The Maven Wrapper verifies the checksum of the .zip Maven distribution and needs unzip for it.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /src
# The reactor needs the parent POM and every module POM; sources of the other services are unused
# but cheap to copy (see .dockerignore for what is left out).
COPY . .
# Tests are run by ./mvnw verify and CI, not here (they would need Docker inside the build).
# The cache mount shares downloaded dependencies between the four service builds.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl "${MODULE}" -am package -Dmaven.test.skip=true \
 && cp "${MODULE}/target/${MODULE}-"*.jar /app.jar

# ---- Runtime ----------------------------------------------------------------------------------
# The JDK image, not the JRE one: eclipse-temurin's JRE leaves out the jdk.random module, and
# odds-feed's RandomGenerator.getDefault() (L32X64MixRandom) needs it.
FROM eclipse-temurin:21-jdk
# curl is part of this image; docker-compose.yml uses it for the /actuator/health check.
WORKDIR /app
COPY --from=build /app.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
