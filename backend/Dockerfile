FROM maven:3.9.6-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml .
# Dependencies in their own layer: unchanged pom.xml reuses the cached layer instead of downloading everything again.
RUN mvn -q -B dependency:go-offline -DskipTests
COPY src ./src
RUN mvn -q -B -DskipTests package

# Select the maintained distro explicitly so a moving default cannot change the runtime OS.
FROM eclipse-temurin:17-jre-noble
WORKDIR /app
# Local native media conversion; the application launches ffmpeg without a shell.
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg \
 && rm -rf /var/lib/apt/lists/*
# Unprivileged runtime identity; uploads is the only writable application path (a volume in production).
RUN groupadd --system --gid 10001 smarttracker \
 && useradd --system --uid 10001 --gid 10001 --home-dir /app --no-create-home --shell /usr/sbin/nologin smarttracker \
 && mkdir -p /app/uploads \
 && chown 10001:10001 /app/uploads
COPY --from=build /workspace/target/trackpro-backend-0.1.0.jar /app/app.jar
ENV TZ=UTC
USER 10001:10001
EXPOSE 8080
# `docker run <image> migrate` runs the one-shot schema migration and exits.
ENTRYPOINT ["java","-Duser.timezone=UTC","-jar","/app/app.jar"]
