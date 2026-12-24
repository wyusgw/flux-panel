# 构建阶段
FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn clean package -DskipTests

# 运行阶段（固定到 Ubuntu 24.04，避免 21-jre 标签漂移到新版本）
FROM eclipse-temurin:21-jre-noble
WORKDIR /app
# 发布版本和 install.sh 校验值，面板生成节点安装命令时使用；不传时命令不做校验
ARG RELEASE_TAG=""
ARG NODE_BUNDLE_SHA256=""
ARG NODE_INSTALL_SHA256=""
ARG NODE_RELEASE_PINS=""
# apt 镜像，默认使用官方 HTTPS 源；可传同时提供 ubuntu 和 ubuntu-ports 的镜像主机名
ARG APT_MIRROR=""
ENV RELEASE_TAG=$RELEASE_TAG
ENV NODE_RELEASE_PINS=$NODE_RELEASE_PINS
ENV NODE_BUNDLE_SHA256=$NODE_BUNDLE_SHA256
ENV NODE_INSTALL_SHA256=$NODE_INSTALL_SHA256
ENV JAVA_OPTS="-Xmx512m -Xms256m -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai"
ENV LANG=en_US.UTF-8
ENV LANGUAGE=en_US:en
ENV LC_ALL=en_US.UTF-8

RUN set -e; \
    for f in /etc/apt/sources.list /etc/apt/sources.list.d/ubuntu.sources; do \
      if [ -f "$f" ]; then \
        sed -Ei \
          -e "s#https?://archive\.ubuntu\.com/#https://${APT_MIRROR:-archive.ubuntu.com}/#g" \
          -e "s#https?://security\.ubuntu\.com/#https://${APT_MIRROR:-security.ubuntu.com}/#g" \
          -e "s#https?://ports\.ubuntu\.com/#https://${APT_MIRROR:-ports.ubuntu.com}/#g" \
          "$f"; \
      fi; \
    done; \
    apt-get -o Acquire::Retries=3 --error-on=any update \
    && apt-get install -y --no-install-recommends fontconfig fonts-dejavu \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build /app/target/*.jar app.jar
EXPOSE 6365

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
