FROM maven:3.9-eclipse-temurin-25 AS dependencies
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src

FROM dependencies AS verify

FROM dependencies AS build
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app
RUN groupadd --gid 10001 parts && useradd --uid 10001 --gid 10001 --no-create-home parts
COPY --from=build /workspace/target/parts-reserve-1.0.0.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
