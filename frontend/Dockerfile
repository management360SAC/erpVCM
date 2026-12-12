# frontend/Dockerfile — build de producción (no expone el dev server de Vite)
FROM node:22 AS build
WORKDIR /app
COPY package*.json ./
RUN npm ci
COPY . .
ARG VITE_API_BASE
ENV VITE_API_BASE=$VITE_API_BASE
# "npm run build" es "tsc -b && vite build". Antes se saltaba el tsc con
# `npx vite build` porque había 135 errores de TypeScript preexistentes; ya
# están resueltos, así que la imagen vuelve a verificar tipos al construirse.
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
