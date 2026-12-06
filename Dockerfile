# Build context: a module directory holding target/*exec.jar (e.g. deployment-all).
#
# The jar is split into Spring Boot's layers, least to most often changed, so a rebuild or push
# only resends the layers that changed: usually just `application` (the Chthonios modules).

# Extraction is platform-independent, so it runs natively on the build host (no emulation for other platforms).
FROM --platform=$BUILDPLATFORM azul-zulu:25-jdk-alpine3.23 AS extract
WORKDIR /build
COPY ./target/*exec.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination extracted

FROM azul-zulu:25-jdk-alpine3.23
RUN adduser -D nonroot
USER nonroot
VOLUME /tmp
WORKDIR /app
COPY --from=extract /build/extracted/dependencies/ ./
COPY --from=extract /build/extracted/spring-boot-loader/ ./
COPY --from=extract /build/extracted/snapshot-dependencies/ ./
COPY --from=extract /build/extracted/application/ ./
# exec replaces the shell, so java is PID 1 and gets docker stop's SIGTERM for a graceful shutdown.
# Spring Boot reads SPRING_PROFILES_ACTIVE from the environment itself; unset, it runs the default profile.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar \"$@\"", "--"]
