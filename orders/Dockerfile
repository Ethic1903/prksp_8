FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /src/target/app.jar .
USER 10001
ENV JAVA_TOOL_OPTIONS="-Xms32m -Xmx180m"
EXPOSE 8080
HEALTHCHECK --interval=6s --timeout=4s --start-period=90s --retries=6 CMD wget -qO- http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"'
ENTRYPOINT ["java","-jar","app.jar"]
