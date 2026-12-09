FROM eclipse-temurin:21-jdk-noble@sha256:dc333cdac241f073941f043792f2a2f9b790bfe7cd98ef2843c08880986708de AS build

WORKDIR /app

COPY gradlew build.gradle settings.gradle ./
COPY gradle ./gradle
COPY src ./src
COPY docs/erd/v2.1/schema.sql ./docs/erd/v2.1/schema.sql

RUN chmod +x gradlew \
    && ./gradlew --no-daemon test bootJar

FROM eclipse-temurin:21-jre-noble@sha256:54999a956a8bf8be9af0052790a6a832bf91a62fad3199fd194c3cc28057fc62

WORKDIR /app

RUN groupadd --system wlp \
    && useradd --system --gid wlp wlp

COPY --from=build /app/build/libs/*.jar /app/app.jar

USER wlp

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
