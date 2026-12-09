# Builds the backend jar, then runs it on a plain JRE.
# Tests are skipped here because they need Postgres and Redis. CI runs them.
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn .mvn
# dependencies get their own layer, so changing the code doesn't download them again
RUN ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests && cp target/pulsevigil-*.jar app.jar

FROM eclipse-temurin:21-jre-noble
RUN useradd --system --no-create-home pulsevigil
WORKDIR /app
COPY --from=build /build/app.jar app.jar
USER pulsevigil
EXPOSE 8080 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
