FROM eclipse-temurin:17-jre
WORKDIR /app
COPY target/yudao-image-worker-*.jar /app/worker.jar
USER 10001:10001
ENTRYPOINT ["java","-XX:MaxRAMPercentage=70","-jar","/app/worker.jar"]