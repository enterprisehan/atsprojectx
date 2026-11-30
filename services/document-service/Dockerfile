ARG JRE_IMAGE=10.10.9.212:5000/eclipse-temurin:21-jre-alpine
FROM ${JRE_IMAGE}
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app \
    && mkdir -p /app /app/storage \
    && chown -R app:app /app

COPY --chown=app:app target/*.jar /app/app.jar
USER app

EXPOSE 8085
ENTRYPOINT ["java", "-jar", "/app/app.jar"]