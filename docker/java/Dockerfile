# Dockerfile for Java 21 Sandbox Execution
FROM eclipse-temurin:21-jdk-alpine

# Create non-root sandbox user
RUN addgroup -g 1000 sandbox && \
    adduser -u 1000 -G sandbox -D -s /bin/sh sandbox

# Set working directory
WORKDIR /workspace
RUN chown -R sandbox:sandbox /workspace

# Switch to non-root user
USER sandbox

CMD ["sh"]
