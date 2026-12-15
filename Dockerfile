# syntax=docker/dockerfile:1

FROM eclipse-temurin:25-jdk AS build
WORKDIR /build/backend
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN chmod +x mvnw
# Dependencies in their own layer, cached between builds as long as pom.xml doesn't change
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY backend/src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package \
    && cp target/*.jar /build/app.jar

FROM eclipse-temurin:25-jre
RUN groupadd --system koach && useradd --system --gid koach --home-dir /app koach
WORKDIR /app
COPY --from=build /build/app.jar app.jar
RUN mkdir -p /imports && chown koach:koach /imports
USER koach
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
