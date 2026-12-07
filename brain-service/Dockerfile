# syntax=docker/dockerfile:1

FROM node:20-alpine AS dashboard-build
WORKDIR /dashboard
COPY pulseops-dashboard/package.json pulseops-dashboard/package-lock.json ./
RUN npm ci
COPY pulseops-dashboard/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-17 AS backend-build
WORKDIR /workspace/brain-service
COPY brain-service/pom.xml ./pom.xml
COPY brain-service/src ./src
COPY --from=dashboard-build /dashboard/dist ./src/main/resources/static
RUN mvn -B -DskipTests -Dexec.skip=true package

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S pulseops && adduser -S pulseops -G pulseops
COPY --from=backend-build /workspace/brain-service/target/*.jar app.jar
RUN chown pulseops:pulseops app.jar
USER pulseops
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]
