# syntax=docker/dockerfile:1
# TransferDB：MySQL 数据导出为多种数据库方言的 SQL（CLI + Web）
# 构建：docker build -t transfer-database:1.0.0 .
# 运行：docker run --rm -p 8080:8080 transfer-database:1.0.0

# ---------------------------------------------------------------- 构建阶段
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 依赖缓存挂在 BuildKit cache mount 上：多次构建只下载一次，且不写进镜像层
COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests package \
 && cp target/transfer-database.jar /build/app.jar

# ---------------------------------------------------------------- 运行阶段
FROM eclipse-temurin:17-jre

LABEL org.opencontainers.image.title="TransferDB" \
      org.opencontainers.image.description="Export MySQL data as dialect-aware SQL (MySQL/PostgreSQL/KingbaseES/Oracle/SQL Server/SQLite/DM8)" \
      org.opencontainers.image.version="1.0.0" \
      org.opencontainers.image.licenses="MIT"

# Web 模式默认只监听 127.0.0.1，容器内必须绑定 0.0.0.0 才能被端口映射访问
ENV LANG=C.UTF-8 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -Dfile.encoding=UTF-8"

# 运行阶段刻意不执行 apt-get：temurin 的 Ubuntu 基础镜像 apt 源不一定可用，
# 健康检查改用 bash 的 /dev/tcp，避免引入任何需要联网安装的包。
RUN groupadd --system --gid 1001 app \
 && useradd --system --uid 1001 --gid app --home-dir /app --shell /usr/sbin/nologin app

WORKDIR /app
COPY --from=build --chown=app:app /build/app.jar /app/transfer-database.jar
RUN mkdir -p /app/exports && chown -R app:app /app

USER app
EXPOSE 8080
VOLUME ["/app/exports"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080"]

# $@ 让命令行参数可以覆盖默认的 web 子命令，例如 web --port 9000 或 export ...
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/transfer-database.jar \"$@\"", "--"]
CMD ["web", "--port", "8080", "--bind", "0.0.0.0"]
