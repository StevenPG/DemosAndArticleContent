# syntax=docker/dockerfile:1.7
# One Dockerfile, several targets. scripts/bench.py builds them all.
#
#   jvm         the extracted jar on a JRE. Most rows run this image; only the
#               flags and environment variables change.
#   aot         jvm plus a JDK 25 AOT cache trained at build time
#   springaot   the app with Spring's build-time generated bean definitions
#   slim        the app built without actuator and Prometheus
#   jdbc        the same API on JdbcClient instead of JPA/Hibernate
#   plain       the same API with no Spring container
#   small       jdbc without actuator plus an AOT cache trained with the small-container flags
#   nmt         jvm on the JDK image, because jcmd is not in the JRE
#   alpine, jdk27   the same files on other runtimes
#   native      GraalVM native image

ARG BUILD_IMAGE=eclipse-temurin:25.0.5.1_2-jdk-noble
ARG NATIVE_BUILD_IMAGE=ghcr.io/graalvm/native-image-community:25.0.2
ARG JRE=eclipse-temurin:25.0.5.1_2-jre-noble

FROM ${BUILD_IMAGE} AS build
ARG GRADLE_ARGS=
WORKDIR /workspace
COPY app/ ./
RUN set -e; \
    pack() { java -Djarmode=tools -jar "$1" extract --destination "/out/$2"; }; \
    ./gradlew --no-daemon --console=plain $GRADLE_ARGS bootJar :plain:extracted; \
    pack build/libs/app.jar jvm; pack jdbc/build/libs/app.jar jdbc; cp -r plain/build/extracted /out/plain; \
    ./gradlew --no-daemon --console=plain $GRADLE_ARGS -Pslim :bootJar :jdbc:bootJar; \
    pack build/libs/app.jar slim; pack jdbc/build/libs/app.jar jdbc-slim; \
    ./gradlew --no-daemon --console=plain $GRADLE_ARGS -Pspringaot :bootJar; \
    pack build/libs/app.jar springaot

FROM ${JRE} AS jre
WORKDIR /app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM jre AS jvm
COPY --from=build /out/jvm .

FROM jre AS slim
COPY --from=build /out/slim .

FROM jre AS springaot
COPY --from=build /out/springaot .

FROM jre AS jdbc
COPY --from=build /out/jdbc .

FROM jre AS plain
COPY --from=build /out/plain .

# Training starts the context without a database: Hibernate is told the dialect
# instead of asking Postgres for it, and Hikari does not connect until first use.
# Train with the flags that change object layout or GC, or the cache is rejected.
FROM jvm AS aot
RUN java -XX:+UseSerialGC -XX:AOTCacheOutput=/app/app.aot -Dspring.context.exit=onRefresh \
      -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
      -jar app.jar

FROM jvm AS aot-coh
RUN java -XX:+UseSerialGC -XX:+UseCompactObjectHeaders -XX:AOTCacheOutput=/app/app.aot \
      -Dspring.context.exit=onRefresh \
      -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
      -jar app.jar

FROM jre AS small
COPY --from=build /out/jdbc-slim .
RUN java -XX:+UseSerialGC -XX:+UseCompactObjectHeaders -XX:AOTCacheOutput=/app/app.aot \
      -Dspring.context.exit=onRefresh -jar app.jar

FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS nmt
WORKDIR /app
COPY --from=build /out/jvm .
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM eclipse-temurin:25.0.5.1_2-jre-alpine AS alpine
WORKDIR /app
COPY --from=build /out/jvm .
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM eclipse-temurin:27.0.1.1_4-jre AS jdk27
WORKDIR /app
COPY --from=build /out/jvm .
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM ${NATIVE_BUILD_IMAGE} AS build-native
ARG GRADLE_ARGS=
WORKDIR /workspace
COPY app/ ./
RUN ./gradlew --no-daemon --console=plain $GRADLE_ARGS -Pnative :nativeCompile

FROM debian:trixie-slim AS native
WORKDIR /app
COPY --from=build-native /workspace/build/native/nativeCompile/flightops /app/flightops
EXPOSE 8080
ENTRYPOINT ["/app/flightops"]
