FROM php:8.3-cli

RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY MintCore-Website-Railway.zip /tmp/mintcore-site.zip
RUN unzip -q /tmp/mintcore-site.zip -d /tmp/mintcore-site \
    && cp -a /tmp/mintcore-site/website/. /app/ \
    && rm -rf /tmp/mintcore-site /tmp/mintcore-site.zip

ENV PORT=8080

CMD ["sh", "-c", "php -S 0.0.0.0:${PORT:-8080} -t /app /app/router.php"]