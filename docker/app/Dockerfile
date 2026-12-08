# Temurin 25.0.5.1+2 JRE on Ubuntu 24.04 (noble), multi-platform index.
ARG APP_BASE_IMAGE=docker.io/library/eclipse-temurin@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd
FROM ${APP_BASE_IMAGE}

WORKDIR /app
COPY build/libs/airbob.jar app.jar
EXPOSE 8080

ENV JAVA_TOOL_OPTIONS="-Duser.timezone=UTC"
ENV JAVA_OPTS=""
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
