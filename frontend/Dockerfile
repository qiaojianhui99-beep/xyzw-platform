# syntax=docker/dockerfile:1.7

# ---- Stage 1: Node 24 + pnpm 10 build ----
FROM node:24-alpine AS builder
WORKDIR /workspace

RUN corepack enable && corepack prepare pnpm@10.33.0 --activate

COPY package.json pnpm-lock.yaml ./
RUN --mount=type=cache,target=/root/.local/share/pnpm/store \
    pnpm install --frozen-lockfile

COPY index.html tsconfig.json tsconfig.app.json tsconfig.node.json tsconfig.e2e.json vite.config.ts ./
COPY public ./public
COPY src ./src

# 仅校验应用与构建配置（e2e 不参与生产镜像构建）
RUN pnpm exec tsc -b tsconfig.app.json tsconfig.node.json && pnpm exec vite build

# ---- Stage 2: Nginx static runtime ----
FROM nginx:1.27-alpine AS runtime

COPY --from=builder /workspace/dist /usr/share/nginx/html

# 独立构建镜像时的最小回退配置；compose.yaml 生产栈会挂载 docker/nginx/*.conf 覆盖
RUN printf '%s\n' \
  'server {' \
  '  listen 80;' \
  '  root /usr/share/nginx/html;' \
  '  index index.html;' \
  '  location = /nginx-health { access_log off; return 200 "ok\n"; }' \
  '  location / { try_files $uri $uri/ /index.html; }' \
  '}' > /etc/nginx/conf.d/default.conf

EXPOSE 80

HEALTHCHECK --interval=10s --timeout=3s --start-period=10s --retries=5 \
    CMD wget -qO- http://127.0.0.1/nginx-health | grep -q 'ok' || exit 1
