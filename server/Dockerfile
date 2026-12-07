# --- Build stage: compile with the Maven wrapper; dependency layer is cached separately from sources.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -q -B dependency:go-offline
COPY src src
RUN ./mvnw -q -B package -DskipTests \
    && java -Djarmode=tools -jar target/graphrag-pr-reviewer-server.jar extract --layers --launcher --destination extracted

# --- Runtime stage: JRE only, non-root user, Spring Boot layered jar for faster rebuilds.
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --create-home app \
    && mkdir -p /models && chown app:app /models
ENV EMBEDDING_CACHE_DIR=/models
WORKDIR /app
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
