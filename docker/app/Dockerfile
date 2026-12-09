# Temurin 25.0.5.1+2 JRE, Ubuntu 24.04(noble), 멀티 플랫폼 인덱스
ARG APP_BASE_IMAGE=docker.io/library/eclipse-temurin@sha256:22979b66470fe2b26bfe2716793388ddcc131cc6965772f1d0383c8154138fdd
FROM ${APP_BASE_IMAGE}

# compose 헬스 검사(wget --spider)가 쓰는 명령
# Temurin 25 JRE 이미지에는 wget이 없어 직접 설치(21 이미지에는 있었음)
RUN apt-get update \
	&& apt-get install -y --no-install-recommends wget \
	&& rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY build/libs/airbob.jar app.jar
EXPOSE 8080

ENV JAVA_TOOL_OPTIONS="-Duser.timezone=UTC"
ENV JAVA_OPTS=""
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
