# Build the Spring Boot application with the supported Java 21 toolchain.
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

# Run only the packaged application in a small, non-root Java 21 image.
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system faceattend && useradd --system --gid faceattend --home-dir /app faceattend
COPY --from=build /workspace/target/faceattend-backend-0.1.0-SNAPSHOT.jar /app/app.jar
USER faceattend
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0"
ENTRYPOINT ["sh", "-c", "exec java -jar /app/app.jar --server.port=${PORT:-8080}"]
