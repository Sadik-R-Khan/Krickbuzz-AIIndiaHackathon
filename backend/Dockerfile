# Multi-stage production Dockerfile for Krikbuzz Live Spring Boot API (Java 21 target on Temurin 25)
FROM eclipse-temurin:25-jdk-noble AS build
RUN apt-get update && apt-get install -y --no-install-recommends maven && rm -rf /var/lib/apt/lists/*
WORKDIR /build

COPY pom.xml ./
RUN mvn -B -q dependency:go-offline || true

COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:25-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --system krikbuzz \
    && useradd --system --gid krikbuzz --create-home --shell /usr/sbin/nologin krikbuzz

WORKDIR /app
COPY --from=build /build/target/krikbuzz-backend-0.1.0.jar /app/app.jar
RUN chown krikbuzz:krikbuzz /app/app.jar

USER krikbuzz
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=25s --retries=6 \
    CMD curl -fsS http://localhost:8080/api/health || exit 1

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
