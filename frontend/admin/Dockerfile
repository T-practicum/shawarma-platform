FROM node:24.22.1-alpine AS build
WORKDIR /app

# Зависимости берём из lock-файла, чтобы сборка повторялась в CI.
COPY package.json package-lock.json ./
RUN npm ci
COPY . .

# Caddy отдаёт админку из /admin/, а API остаётся в /api/v1.
# Демо-воркер нужен только при запуске Vite в режиме demo.
RUN VITE_API_BASE_URL=/api/v1 npm run build -- --base=/admin/ \
    && rm -f dist/mockServiceWorker.js

FROM nginx:1.30.9-alpine AS runtime
# Стабильная конфигурация и healthcheck идут до копирования собранного бандла.
COPY infra/nginx.conf /etc/nginx/conf.d/default.conf
HEALTHCHECK --interval=5s --timeout=3s --retries=6 \
  CMD wget -q -O /dev/null http://127.0.0.1/index.html || exit 1

COPY --from=build /app/dist/ /usr/share/nginx/html/
