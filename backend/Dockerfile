FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -B -ntp clean package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build --chown=10001:10001 /build/target/backend.jar /app/backend.jar
USER 10001:10001
EXPOSE 8088
ENTRYPOINT ["java", "-jar", "/app/backend.jar"]
