# Этап сборки: JDK и Gradle для подпроекта bots-gateway.
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
WORKDIR /workspace

# Сначала копируем файлы сборки и прогреваем кэш зависимостей.
COPY gradlew build.gradle settings.gradle lombok.config ./
COPY gradle ./gradle
COPY config ./config
COPY services/bots-gateway/build.gradle ./services/bots-gateway/
RUN chmod +x gradlew && ./gradlew --no-daemon :services:bots-gateway:dependencies --configuration runtimeClasspath > /dev/null

COPY services/bots-gateway/src/main ./services/bots-gateway/src/main
RUN ./gradlew --no-daemon :services:bots-gateway:bootJar

# Этап запуска: минимальный JRE, стабильные слои выше JAR-файла.
FROM eclipse-temurin:25.0.5.1_2-jre-noble AS runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app

COPY services/bots-gateway/max-root.pem /app/max-root.pem
COPY services/bots-gateway/entrypoint.sh /usr/local/bin/entrypoint.sh
# Отдельный truststore для MAX: штатный cacerts JVM не меняется и используется при MAX_ENABLED=false.
RUN chmod +x /usr/local/bin/entrypoint.sh \
    && echo "aa800ef345422d6158c6fafe1c06c429dbda21c3df4bb1ccb45a920ec1111399  max-root.pem" | sha256sum -c - \
    && cp "$JAVA_HOME/lib/security/cacerts" /app/max-cacerts \
    && keytool -importcert -noprompt -keystore /app/max-cacerts -storepass changeit -alias max-russian-trusted-root -file max-root.pem \
    && chmod 0444 /app/max-cacerts

EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]

COPY --from=build --chown=10001:10001 /workspace/services/bots-gateway/build/libs/bots-gateway*.jar /app/app.jar
RUN test -s /app/app.jar
