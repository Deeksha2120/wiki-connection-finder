FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /build
COPY pom.xml mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY src/main/ src/main/
RUN sh ./mvnw -B -ntp -Dmaven.test.skip=true package \
    && cp target/wiki-connection-finder-*.jar /build/app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S -g 10001 wikilink \
    && adduser -S -D -H -u 10001 -G wikilink wikilink
WORKDIR /app
COPY --from=build /build/app.jar /app/app.jar

# Leave memory for the JVM's native allocations and the HTTP worker threads.
ENV JAVA_TOOL_OPTIONS="-Xms64m -Xmx224m -Xss512k -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:MaxDirectMemorySize=32m -XX:ReservedCodeCacheSize=48m -XX:+ExitOnOutOfMemoryError" \
    SPRING_TASK_EXECUTION_POOL_CORESIZE=2 \
    SPRING_TASK_EXECUTION_POOL_MAXSIZE=2 \
    SPRING_TASK_EXECUTION_POOL_QUEUECAPACITY=0 \
    SERVER_TOMCAT_THREADS_MAX=12 \
    SERVER_TOMCAT_THREADS_MINSPARE=2 \
    SERVER_TOMCAT_MAXCONNECTIONS=64 \
    SERVER_TOMCAT_ACCEPTCOUNT=16 \
    CONNECTION_SEARCH_PROSE_CACHE_MAX_ARTICLES=64

USER 10001:10001
EXPOSE 8080 10000
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s \
    CMD wget -q -O /dev/null "http://127.0.0.1:${PORT:-8080}/api/health" || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
