FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /workspace
COPY gradlew build.gradle settings.gradle lombok.config ./
COPY gradle ./gradle
COPY config ./config
COPY services/bots-gateway/build.gradle ./services/bots-gateway/
COPY services/bots-gateway/src/main ./services/bots-gateway/src/main
RUN chmod +x gradlew && ./gradlew --no-daemon :services:bots-gateway:bootJar

FROM eclipse-temurin:25-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /workspace/services/bots-gateway/build/libs/bots-gateway*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
