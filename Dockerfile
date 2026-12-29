FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml ./
RUN mvn -q -DskipTests dependency:go-offline || true
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/global-ai-0.1.0.jar /app/app.jar
ENV PORT=10000
EXPOSE 10000
ENTRYPOINT ["sh","-c","exec java -jar /app/app.jar --spring.profiles.active=live,production,render-demo --server.address=0.0.0.0 --server.port=${PORT:-10000}"]
