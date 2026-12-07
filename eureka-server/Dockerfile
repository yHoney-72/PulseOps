FROM eclipse-temurin:17-jre

WORKDIR /app

RUN groupadd -r -g 1001 pulseops && useradd -r -u 1001 -g pulseops pulseops

COPY target/eureka-server-0.0.1-SNAPSHOT.jar app.jar
RUN chown pulseops:pulseops app.jar

USER pulseops

EXPOSE 8761

ENTRYPOINT ["java", "-jar", "app.jar"]
