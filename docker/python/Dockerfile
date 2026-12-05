# Dockerfile for Python 3 Sandbox Execution
FROM python:3.12-alpine

# Create non-root sandbox user
RUN addgroup -g 1000 sandbox && \
    adduser -u 1000 -G sandbox -D -s /bin/sh sandbox

# Set working directory
WORKDIR /workspace
RUN chown -R sandbox:sandbox /workspace

# Switch to non-root user
USER sandbox

CMD ["sh"]
