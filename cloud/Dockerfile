# Multi-stage build for ZhiZhang E2EE Cloud Sync Server + React Web UI
FROM node:22-alpine AS web-builder
WORKDIR /build/web
COPY cloud/web/package*.json ./
RUN npm ci
COPY cloud/web/ ./
RUN npm run build

FROM node:22-alpine AS server-builder
WORKDIR /build/server
COPY cloud/server/package*.json ./
RUN npm ci
COPY cloud/server/ ./
RUN npm run build

FROM node:22-alpine AS runtime
WORKDIR /app
ENV NODE_ENV=production
ENV PORT=8787
ENV DATA_DIR=/data
ENV WEB_DIST_DIR=/app/web-dist

COPY --from=server-builder /build/server/package.json ./
COPY --from=server-builder /build/server/dist ./dist
COPY --from=web-builder /build/web/dist ./web-dist

RUN apk add --no-cache su-exec && mkdir -p /data && chown -R node:node /data /app
EXPOSE 8787

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8787/api/v1/health || exit 1

CMD ["sh", "-c", "chown -R node:node /data && exec su-exec node node dist/index.js"]
