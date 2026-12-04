FROM alpine:3.21 AS website

RUN apk add --no-cache unzip
WORKDIR /app
COPY website.zip /tmp/website.zip
RUN unzip -q /tmp/website.zip -d /tmp/site \
    && cp -a /tmp/site/website/. /app/ \
    && rm -rf /tmp/site /tmp/website.zip

FROM php:8.3-cli

WORKDIR /app
COPY --from=website /app/ /app/

ENV PORT=8080

CMD ["sh", "-c", "php -S 0.0.0.0:${PORT:-8080} -t /app /app/router.php"]
