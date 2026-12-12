# ---- stage 1: build the jar ----
FROM eclipse-temurin:21-jdk AS build

WORKDIR /build

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B package -DskipTests

# ---- stage 2: runtime ----
FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /build/target/OwnAttitudeShop-0.0.1-SNAPSHOT.jar app.jar

RUN useradd -r -s /usr/sbin/nologin cejky1998

USER cejky1998

ENTRYPOINT ["java", "-jar", "app.jar"]
