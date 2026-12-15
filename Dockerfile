# Этап сборки: JDK содержит компилятор и инструменты Gradle.
FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /workspace

# копируем все с локального компьютера в контейнер по пути /workspace
COPY gradlew build.gradle settings.gradle lombok.config ./
# тут будет путь (пк)->(контейнер/workspace) /workspace/gradle
COPY gradle ./gradle
COPY services/bots-gateway/build.gradle ./services/bots-gateway/
COPY config ./config
RUN chmod +x gradlew
COPY src ./src
COPY docs/api ./docs/api
# bootJar собирает приложение в JAR; тесты запускаются отдельно через make test.
RUN ./gradlew --no-daemon :bootJar

# Этап запуска: готовому JAR достаточно JRE, исходники и Gradle сюда не копируем.
FROM eclipse-temurin:25-jre-noble AS runtime
# curl нужен Compose для HTTP-проверки готовности Java-приложения.
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app

# из-за --from=build теперь первый аргумент COPY указывает на файлы внутри контейнера build, а не на локальный компьютер
COPY --from=build /workspace/build/libs/shawarma-*.jar /app/app.jar
# проверка, что файл существует и не пустой
RUN test -s /app/app.jar

# Запускаем Java без прав root, с числовыми UID/GID 10001:10001.
USER 10001:10001
EXPOSE 8080
# Java запускается напрямую и получает сигналы остановки от Docker.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
