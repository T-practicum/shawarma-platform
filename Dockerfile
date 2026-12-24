# Этап сборки: JDK содержит компилятор и инструменты Gradle.
FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
WORKDIR /workspace

# Сначала копируем только файлы сборки и прогреваем кэш зависимостей Gradle.
COPY gradlew build.gradle settings.gradle lombok.config ./
COPY gradle ./gradle
COPY services/bots-gateway/build.gradle ./services/bots-gateway/
COPY config ./config
RUN chmod +x gradlew && ./gradlew --no-daemon :dependencies --configuration runtimeClasspath > /dev/null

# Исходники и OpenAPI-контракты копируем после прогрева зависимостей.
COPY src ./src
COPY docs/api ./docs/api
# bootJar собирает приложение в JAR; тесты запускаются отдельно в CI и через make test.
RUN ./gradlew --no-daemon :bootJar

# Этап запуска: готовому JAR достаточно JRE, исходники и Gradle сюда не копируем.
FROM eclipse-temurin:25.0.5.1_2-jre-noble AS runtime
# Стабильные слои идут первыми, чтобы docker pull на сервере скачивал только новый JAR.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
EXPOSE 8080
# Запускаем Java без прав root, с числовыми UID/GID 10001:10001.
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

# Изменяемый слой с JAR-файлом кладём в самом конце.
COPY --from=build --chown=10001:10001 /workspace/build/libs/shawarma-*.jar /app/app.jar
RUN test -s /app/app.jar
