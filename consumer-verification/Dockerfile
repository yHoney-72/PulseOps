# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace

COPY pulseops-spring-boot-starter/pom.xml ./pulseops-spring-boot-starter/pom.xml
COPY pulseops-spring-boot-starter/src ./pulseops-spring-boot-starter/src
RUN mvn -B -f pulseops-spring-boot-starter/pom.xml -DskipTests install

COPY consumer-verification/pom.xml ./consumer-verification/pom.xml
COPY consumer-verification/src ./consumer-verification/src
RUN mvn -B -f consumer-verification/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S pulseops && adduser -S pulseops -G pulseops
COPY --from=build /workspace/consumer-verification/target/*.jar app.jar
RUN chown pulseops:pulseops app.jar
USER pulseops
EXPOSE 8089
ENTRYPOINT ["java", "-jar", "app.jar"]
