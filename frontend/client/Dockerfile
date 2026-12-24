FROM node:24.22.1-alpine AS build
WORKDIR /app

COPY package.json package-lock.json .npmrc ./
RUN npm ci
COPY . .
ARG VITE_YANDEX_TILES_API_KEY
ARG VITE_OSM_TILE_URL
ARG VITE_OSM_TILE_ATTRIBUTION
RUN npm run api:check && npm run build

FROM nginx:1.30.9-alpine AS runtime
# Стабильная конфигурация, переменные и healthcheck идут до копирования бандла.
ENV API_UPSTREAM=app:8080
ENV MAX_BOT_NAME=""
EXPOSE 80
COPY infra/nginx/default.conf.template /etc/nginx/templates/default.conf.template
HEALTHCHECK --interval=30s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1/health || exit 1

COPY --from=build /app/dist /usr/share/nginx/html
