FROM eclipse-temurin:21-jre

ARG GH_VERSION=11.1

RUN apt-get update \
 && apt-get install -y --no-install-recommends osmium-tool curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app
RUN curl -fL -o graphhopper-web.jar \
    "https://repo1.maven.org/maven2/com/graphhopper/graphhopper-web/${GH_VERSION}/graphhopper-web-${GH_VERSION}.jar"

COPY config.yml /config/config.yml
COPY custom_models /config/custom_models
COPY avvio.sh /app/avvio.sh
RUN chmod +x /app/avvio.sh

EXPOSE 8989
CMD ["/app/avvio.sh"]
