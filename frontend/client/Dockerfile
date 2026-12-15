FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
RUN npm ci
COPY . .
ARG VITE_MAX_BOT_NAME
ARG VITE_YANDEX_TILES_API_KEY
ARG VITE_OSM_TILE_URL
ARG VITE_OSM_TILE_ATTRIBUTION
RUN npm run api:check && npm run build

FROM nginx:1.30-alpine
ENV API_UPSTREAM=app:8080
COPY infra/nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
HEALTHCHECK --interval=30s --timeout=3s CMD wget -q -O /dev/null http://127.0.0.1/health || exit 1
