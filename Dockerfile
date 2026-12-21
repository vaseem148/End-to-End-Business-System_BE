# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/root/.m2 \
    sh mvnw -B -ntp -q package -Dmaven.test.skip=true \
 && java -Djarmode=tools -jar target/mizan-api.jar extract --destination /app

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN useradd --system --uid 10001 mizan && chown mizan /app
COPY --from=build --chown=mizan /app .
USER mizan

# Made for 512 MB. The same options have to be used for the cache below, or Java ignores it.
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:+UseCompactObjectHeaders -Xmx230m -XX:MaxMetaspaceSize=170m -XX:ReservedCodeCacheSize=64m -Xss512k"

# Starts once without a database and remembers the loaded classes. That halves the time in which a
# sleeping server wakes up.
RUN java -XX:AOTCacheOutput=mizan.aot -Dspring.context.exit=onRefresh -jar mizan-api.jar \
      --spring.flyway.enabled=false --spring.jpa.hibernate.ddl-auto=none \
      --spring.datasource.url=jdbc:postgresql://localhost/none \
      --spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
      --spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false

EXPOSE 4012
CMD ["java", "-XX:AOTCache=mizan.aot", "-jar", "mizan-api.jar"]
