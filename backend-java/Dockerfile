# Multi-stage build: compile with the full JDK, ship on the JRE.
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /build

# Cache dependencies separately from source so code edits do not re-download.
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre

WORKDIR /app

# git is required for branch/commit/push; docker-cli lets the sandbox runner
# drive the host daemon through the mounted socket.
RUN apt-get update && apt-get install -y --no-install-recommends \
        git curl docker.io \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build /build/target/autonomous-swe-agent-*.jar app.jar

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
