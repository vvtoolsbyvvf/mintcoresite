FROM alpine:3.21 AS website

RUN apk add --no-cache unzip
WORKDIR /app
COPY website.zip /tmp/website.zip
RUN unzip -q /tmp/website.zip -d /tmp/site \
    && cp -a /tmp/site/website/. /app/ \
    && rm -rf /tmp/site /tmp/website.zip

FROM php:8.3-cli

RUN apt-get update \
    && apt-get install -y --no-install-recommends nodejs \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY --from=website /app/ /app/

ENV PORT=8080

CMD ["node", "/app/live-relay.js"]
