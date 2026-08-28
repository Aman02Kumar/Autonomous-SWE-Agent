# Build the SPA, then serve the static bundle from nginx.
FROM node:20-alpine AS build

WORKDIR /build

# Cache dependencies separately from source so code edits do not re-install.
COPY package.json package-lock.json* ./
RUN npm ci

COPY . .
RUN npm run build

FROM nginx:alpine

COPY --from=build /build/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 80

HEALTHCHECK --interval=30s --timeout=5s \
    CMD wget -q --spider http://localhost/ || exit 1
