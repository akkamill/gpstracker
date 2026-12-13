# The server image, built from the source inside Docker, so a computer needs only Docker:
#
#   docker compose up --build -d
#
# The build context is the project folder (see compose.yaml), because the server uses the
# shared modules (model, domain, tracing, simulator). The Android app is left out
# (-PserverOnly=true), so no Android SDK is needed.

# 1. Build
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle/ gradle/
# gradlew may come with Windows line endings from a Windows checkout
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew
COPY tracing/ tracing/
COPY model/ model/
COPY telematics/ telematics/
COPY domain/ domain/
COPY simulator/ simulator/
COPY server/ server/
# Gradle and the libraries are downloaded once and kept in a Docker cache for later builds
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew :server:installDist -PserverOnly=true --no-daemon --console=plain -q \
    # some jars come out of Gradle's cache readable by root only; the server runs as a plain user
    && chmod -R a+rX server/build/install

# 2. Run: only the finished server and a Java runtime
FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S drivemetrics && adduser -S drivemetrics -G drivemetrics
WORKDIR /app
COPY --from=build /src/server/build/install/server/ /app/
USER drivemetrics

EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=3 \
    CMD wget -qO- http://localhost:8080/health || exit 1
ENTRYPOINT ["/app/bin/server"]
