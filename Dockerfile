# syntax=docker/dockerfile:1.7

# =========================
# 1) BUILD STAGE
# =========================
FROM eclipse-temurin:25-jdk AS builder

WORKDIR /build

# Copy only what is necessary to maximize layer caching
COPY gradlew .
COPY gradle gradle
COPY build.gradle.kts settings.gradle.kts gradle.properties ./

RUN chmod +x gradlew

RUN --mount=type=cache,target=/root/.gradle/wrapper,sharing=locked \
    --mount=type=cache,target=/root/.gradle/caches,sharing=locked \
    for i in 1 2 3; do \
      ./gradlew --version --no-daemon && break || { echo "Retrying Gradle download ($i/3)..."; sleep 5; }; \
    done

RUN --mount=type=cache,target=/root/.gradle/wrapper,sharing=locked \
    --mount=type=cache,target=/root/.gradle/caches,sharing=locked \
    for i in 1 2 3; do \
      ./gradlew dependencies --no-daemon && break || { echo "Retrying Gradle dependencies ($i/3)..."; sleep 5; }; \
    done

# Now copy the source code (invalidates cache only from here)
COPY src src

ENV APP_LOG_LEVEL=INFO \
    APPLICATION_NAME=stuverp

RUN mkdir -p src/main/resources/graphql-client src/main/resources/schema && \
    touch src/main/resources/graphql-client/placeholder.graphqls

# NOTA: este paso también necesita retry — es el más pesado y el que más
# probabilidad tiene de toparse con un hipo de red o TLS a mitad de descarga
# (justo lo que pasó: SSLHandshakeException bajando la distribución de Gradle).
RUN --mount=type=cache,target=/root/.gradle/wrapper,sharing=locked \
    --mount=type=cache,target=/root/.gradle/caches,sharing=locked \
    for i in 1 2 3; do \
      ./gradlew clean bootJar -x test --no-daemon --build-cache && break || { \
        echo "Retrying bootJar build ($i/3)..."; \
        rm -rf /root/.gradle/wrapper/dists/*/*.zip.lck /root/.gradle/wrapper/dists/*/*.part 2>/dev/null || true; \
        sleep 5; \
      }; \
    done

# =========================
# 2) RUNTIME STAGE
# =========================
FROM eclipse-temurin:25-jre-alpine AS runtime

# tini: PID 1 correct to forward signals (SIGTERM) and avoid zombies.
# curl: used only by the HEALTHCHECK.
RUN apk add --no-cache tini curl \
    && addgroup -S spring && adduser -S spring -G spring \
    && mkdir -p /tmp/heapdumps && chown spring:spring /tmp/heapdumps

WORKDIR /app

# If your artifact changes version, pass it via build-arg:
#   docker build --build-arg JAR_FILE=stuverp-1.2.0.jar .
ARG JAR_FILE=stuverp-0.0.1-SNAPSHOT.jar
COPY --from=builder --chown=spring:spring /build/build/libs/${JAR_FILE} /app/app.jar

USER spring

EXPOSE 8080

# Requires spring-boot-starter-actuator with /actuator/health enabled.
HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
  CMD curl -fs http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1

# JVM afinada para contenedores + arranque rápido + apagado limpio.
# - InitialRAMPercentage evita que el heap arranque en 0 y sufra resize constante.
# - ExitOnOutOfMemoryError: mata el proceso en vez de dejarlo zombie; deja que
#   el orquestador (docker/k8s) lo reinicie limpio.
# - Se usa tini como entrypoint real para propagar señales correctamente.
ENTRYPOINT ["tini", "--", "java", \
  "-XX:+UseContainerSupport", \
  "-XX:InitialRAMPercentage=50.0", \
  "-XX:MaxRAMPercentage=75.0", \
  "-XX:+UseG1GC", \
  "-XX:MaxGCPauseMillis=200", \
  "-XX:+ParallelRefProcEnabled", \
  "-XX:+ExitOnOutOfMemoryError", \
  "-XX:+HeapDumpOnOutOfMemoryError", \
  "-XX:HeapDumpPath=/tmp/heapdumps", \
  "-Djava.security.egd=file:/dev/./urandom", \
  "-Dfile.encoding=UTF-8", \
  "-jar", "/app/app.jar"]