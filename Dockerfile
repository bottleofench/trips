FROM eclipse-temurin:26-jdk AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle ./gradle
COPY src ./src
RUN --mount=type=cache,target=/root/.gradle,sharing=locked sh ./gradlew bootJar --no-daemon -x test

FROM eclipse-temurin:26-jre
WORKDIR /app
COPY --from=build /src/build/libs/app.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]
