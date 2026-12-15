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
ARG MAX_ENABLED=false
COPY services/bots-gateway/max-root.pem /app/max-root.pem
# Только JVM образа gateway с MAX. Проверяем байты PEM до импорта, сохраняем штатные корни JDK.
RUN if [ "$MAX_ENABLED" = true ]; then \
      echo "aa800ef345422d6158c6fafe1c06c429dbda21c3df4bb1ccb45a920ec1111399  max-root.pem" | sha256sum -c - && \
      keytool -importcert -noprompt -cacerts -storepass changeit -alias max-russian-trusted-root -file max-root.pem; \
    fi
COPY --from=build /workspace/services/bots-gateway/build/libs/bots-gateway*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
