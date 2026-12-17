FROM maven:3.9.9-eclipse-temurin-17-alpine AS builder
WORKDIR /workspace

COPY pom.xml .
COPY common-events/pom.xml common-events/pom.xml
COPY expense-service/pom.xml expense-service/pom.xml
COPY budget-service/pom.xml budget-service/pom.xml
COPY subscription-service/pom.xml subscription-service/pom.xml
COPY debt-service/pom.xml debt-service/pom.xml
COPY notification-service/pom.xml notification-service/pom.xml

RUN mvn dependency:go-offline -B

COPY common-events/src common-events/src
COPY expense-service/src expense-service/src
COPY budget-service/src budget-service/src
COPY subscription-service/src subscription-service/src
COPY debt-service/src debt-service/src
COPY notification-service/src notification-service/src

ARG MODULE
RUN mvn package -pl common-events,${MODULE} -am -DskipTests -B

FROM eclipse-temurin:17-jre-alpine
ARG MODULE
WORKDIR /app
COPY --from=builder /workspace/${MODULE}/target/${MODULE}-1.0.0.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
