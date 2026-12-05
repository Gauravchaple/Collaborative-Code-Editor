# Dockerfile for C++ Sandbox Execution
FROM alpine:3.20

# Install g++ compiler and standard libraries
RUN apk add --no-cache g++ make libstdc++

# Create non-root sandbox user
RUN addgroup -g 1000 sandbox && \
    adduser -u 1000 -G sandbox -D -s /bin/sh sandbox

# Set working directory
WORKDIR /workspace
RUN chown -R sandbox:sandbox /workspace

# Switch to non-root user
USER sandbox

CMD ["sh"]
