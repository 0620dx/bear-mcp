FROM eclipse-temurin:17-jdk-jammy AS jdk
RUN jlink --add-modules java.base,java.logging,java.management,java.naming,java.net.http,java.sql,java.xml,jdk.crypto.ec,jdk.httpserver,jdk.unsupported,jdk.charsets,jdk.localedata --strip-debug --no-man-pages --no-header-files --output /runtime
FROM python:3.12-slim-bookworm
COPY --from=jdk /runtime /opt/java
ENV PATH="/opt/java/bin:${PATH}" BEAR_DOCKER=1 BEAR_DATA=/data PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1
WORKDIR /app
RUN mkdir /data && chown 10001:10001 /data
COPY build/install/bear-mcp/lib /app/build/install/bear-mcp/lib
COPY scripts /app/scripts
USER 10001:10001
CMD ["python", "scripts/console_demo.py"]
