# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml ./pom.xml
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S pulseops && adduser -S pulseops -G pulseops
COPY --from=build /app/target/*.jar app.jar
RUN chown pulseops:pulseops app.jar
USER pulseops
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
