FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S pulseops && adduser -S pulseops -G pulseops
COPY target/*.jar app.jar
RUN chown pulseops:pulseops app.jar
USER pulseops
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "app.jar"]
