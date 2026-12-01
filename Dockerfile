FROM eclipse-temurin:26-jdk AS build
WORKDIR /src
COPY . .
RUN chmod +x gradlew && ./gradlew bootJar --no-daemon -x test

FROM eclipse-temurin:26-jre
WORKDIR /app
COPY --from=build /src/build/libs/app.jar app.jar
ENTRYPOINT ["java", "-jar", "app.jar"]