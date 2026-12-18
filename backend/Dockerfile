# syntax=docker/dockerfile:1.7

# ---- Stage 1: Maven build (game-protocol + app) ----
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

# 先复制 Maven Wrapper 与 POM，利用 BuildKit Maven 缓存复用依赖
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY game-protocol/pom.xml game-protocol/pom.xml
COPY app/pom.xml app/pom.xml

RUN sed -i 's/\r$//' mvnw && chmod +x mvnw

COPY game-protocol/src game-protocol/src
COPY app/src app/src

RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw package -DskipTests -B -ntp \
    && cp app/target/app-*.jar /workspace/app.jar

# ---- Stage 2: Minimal JRE runtime (API / Worker 共用镜像) ----
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

ENV TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

RUN addgroup -S xyzw && adduser -S xyzw -G xyzw

COPY --from=builder --chown=xyzw:xyzw /workspace/app.jar /app/app.jar

USER xyzw
EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=6 \
    CMD wget -qO- http://127.0.0.1:8080/actuator/health | grep -q '"UP"' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
