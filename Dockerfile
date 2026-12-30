# syntax=docker/dockerfile:1.7

# The repository's git metadata. A normal checkout has a .git directory, copied here as-is. In a
# git worktree .git is only a pointer file to a directory outside the build context, so
# scripts/docker-build.sh passes a real one as the named build context "gitdir", which replaces
# this stage (docker build --build-context gitdir=<a .git directory>).
FROM scratch AS gitdir
COPY .git /

# IP-to-city database for the locations in the profile's session list: DB-IP City Lite (CC BY 4.0),
# published monthly. CI rebuilds this stage every time (no-cache-filters); if the download fails, the
# image is built without it and sessions show no location.
FROM alpine:3.22 AS geoip
RUN mkdir /geoip && cd /geoip && \
    year=$(date +%Y) && month=$(date +%m) && month=${month#0} && \
    previous=$(if [ "$month" -gt 1 ]; then printf '%d-%02d' "$year" $((month - 1)); else printf '%d-12' $((year - 1)); fi) && \
    for edition in "$(date +%Y-%m)" "$previous"; do \
        if wget -q -O city.mmdb.gz "https://download.db-ip.com/free/dbip-city-lite-$edition.mmdb.gz" && gunzip city.mmdb.gz; then break; fi; \
        rm -f city.mmdb.gz city.mmdb; \
    done; \
    [ -f city.mmdb ] || echo "WARNING: no GeoIP database downloaded"

FROM node:24-bookworm AS frontend-build

WORKDIR /workspace/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
RUN npm run package

FROM eclipse-temurin:25-jdk AS build

WORKDIR /workspace

# Keep the Gradle wrapper distribution and all resolved dependencies *inside the image layer*
# rather than in a `--mount=type=cache`: BuildKit cache mounts are not part of what
# `cache-to: type=gha` exports, so on CI's fresh runners they start empty every run and Gradle
# re-downloaded its distribution and every dependency on each build. A plain directory in the
# primed layer below is exported/restored with the layer cache and survives across runs.
ENV GRADLE_USER_HOME=/workspace/.gradle-home

# Copy Gradle wrapper and build descriptors first for better layer reuse. Only files that affect
# dependency resolution belong here - anything that changes on every merge (CHANGELOG.md, sources)
# would invalidate the primed dependency layer below and force a full re-download.
COPY gradle ./gradle
COPY gradlew gradlew.bat settings.gradle.kts build.gradle.kts gradle.properties ./
COPY spybot-core/build.gradle.kts spybot-core/build.gradle.kts
COPY spybot-web/build.gradle.kts spybot-web/build.gradle.kts
COPY spybot-recorder/build.gradle.kts spybot-recorder/build.gradle.kts

# Prime dependency/plugin caches before copying source files.
RUN chmod +x ./gradlew && \
    ./gradlew --no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process -Dkotlin.incremental=false :spybot-core:dependencies :spybot-web:dependencies

COPY CHANGELOG.md ./
COPY spybot-core ./spybot-core
COPY spybot-web ./spybot-web
COPY --from=frontend-build /workspace/frontend/output ./frontend/output

# Bind-mount the gitdir stage (read-only, not COPY'd into the build stage) so the git-properties
# Gradle plugin and the changelog grouping can read the real history; it changes every commit, so
# COPY-ing it would bust the dependency-priming layer cache.
RUN --mount=type=bind,from=gitdir,source=/,target=.git,readonly \
    ./gradlew --no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process -Dkotlin.incremental=false :spybot-web:bootJar

FROM eclipse-temurin:25-jre

# curl is what the Compose healthcheck uses to ask the actuator health endpoint whether the app is up.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY --from=build /workspace/spybot-web/build/libs/app.jar app.jar
COPY --from=build /workspace/spybot-web/build/sentry-agent/sentry-opentelemetry-agent.jar sentry-opentelemetry-agent.jar

COPY --from=geoip /geoip /app/geoip
ENV SPYBOT_GEOIP_DATABASE=/app/geoip/city.mmdb

EXPOSE 8000

# The agent handles OpenTelemetry bytecode instrumentation (JDBC/jOOQ, HTTP, etc.) for
# fine-grained spans; SENTRY_AUTO_INIT=false stops it from also calling Sentry.init() itself, so
# the Spring Boot integration (configured via application.yml) remains the single init path. The
# OTel SDK's own auto-configuration otherwise defaults to also exporting via OTLP to a local
# collector on localhost:4317/4318, which doesn't exist here - disable those exporters since
# spans/logs reach Sentry through its own processor, not OTLP (per getsentry/sentry-java's
# sentry-opentelemetry README).
ENV SENTRY_AUTO_INIT=false
ENV OTEL_TRACES_EXPORTER=none
ENV OTEL_METRICS_EXPORTER=none
ENV OTEL_LOGS_EXPORTER=none
ENTRYPOINT ["java", "-javaagent:/app/sentry-opentelemetry-agent.jar", "-jar", "/app/app.jar"]
