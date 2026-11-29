# syntax=docker/dockerfile:1
ARG NODE_IMAGE=192.168.1.7:5000/node:20-alpine
ARG JRE_IMAGE=192.168.1.7:5000/eclipse-temurin:21-jre-alpine

FROM ${NODE_IMAGE} AS frontend-build
WORKDIR /frontend

COPY --from=frontend-src package.json package-lock.json ./
RUN npm ci

COPY --from=frontend-src . .
RUN npm run build

FROM ${JRE_IMAGE}
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app

COPY target/*.jar /app/app.jar
COPY --from=frontend-build /frontend/dist /app/frontend

RUN chown -R app:app /app
USER app

EXPOSE 8080 8091
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

