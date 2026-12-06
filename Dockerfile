FROM azul-zulu:25-jdk-alpine3.23
RUN adduser -D nonroot
USER nonroot
VOLUME /tmp
WORKDIR /app
COPY ./target/*exec.jar /app/app.jar
ENTRYPOINT java ${JAVA_OPTS} -Dspring.profiles.active=${SPRING_PROFILES_ACTIVE} -jar /app/app.jar
