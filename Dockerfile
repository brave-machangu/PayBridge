# PayBridge container image: a multi-stage build.
# Stage 1 compiles and packages the application; stage 2 contains only a JRE and the packaged jar.

# ---- Stage 1: build ----
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace

# Copy the build definition before the source code. The dependency download below is then cached
# as its own layer and runs again only when pom.xml or the Maven Wrapper changes.
COPY --chmod=0755 mvnw ./
COPY .mvn/ .mvn/
COPY pom.xml ./
RUN ./mvnw -B --no-transfer-progress dependency:go-offline

COPY src/ src/
# Tests are not run here: CI runs the full suite against PostgreSQL before it builds this image.
RUN ./mvnw -B --no-transfer-progress package -DskipTests \
    && cp target/paybridge-*.jar app.jar

# ---- Stage 2: runtime ----
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Run as an unprivileged system user. The numeric ID lets platforms verify that the user is not root.
RUN addgroup -S -g 10001 paybridge \
    && adduser -S -D -H -u 10001 -G paybridge paybridge

# Only the packaged application is copied from the build stage. It stays owned by root, so the
# application user can read it but not modify it.
COPY --from=build /workspace/app.jar app.jar

USER 10001:10001
EXPOSE 8080

# Exec form makes Java process 1, so it receives the stop signal and Spring Boot shuts down cleanly.
# MaxRAMPercentage sizes the heap from the container's memory limit instead of the JVM's 25% default.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
