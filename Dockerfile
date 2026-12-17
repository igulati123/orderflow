FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -B -ntp clean verify
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=builder /app/target/orderflow-1.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-Xmx320m","-jar","app.jar"]
