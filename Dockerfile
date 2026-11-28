FROM dunglas/frankenphp:1-php8.4-alpine

WORKDIR /app/backend

RUN install-php-extensions ctype curl mbstring pdo_mysql sodium \
    && cp "$PHP_INI_DIR/php.ini-production" "$PHP_INI_DIR/php.ini"

COPY deploy/Caddyfile /etc/caddy/Caddyfile
COPY backend/bootstrap.php ./
COPY backend/src ./src
COPY backend/public/index.php ./public/index.php

ENV PORT=80

CMD ["frankenphp", "run", "--config", "/etc/caddy/Caddyfile"]
