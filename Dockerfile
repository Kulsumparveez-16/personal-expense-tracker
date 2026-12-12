FROM eclipse-temurin:17-jre
WORKDIR /app
RUN mkdir -p /app/data && chown -R 10001:10001 /app
COPY --chown=10001:10001 target/expense-tracker.jar /app/app.jar
USER 10001:10001
ENV DATA_FILE=/app/data/expenses.tsv
ENV HOST=0.0.0.0
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=10s --start-period=15s --retries=3 CMD ["java", "-jar", "/app/app.jar", "--healthcheck"]
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
