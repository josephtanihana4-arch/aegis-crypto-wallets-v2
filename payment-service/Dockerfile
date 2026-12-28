FROM node:22-alpine
WORKDIR /app
COPY package.json package-lock.json* ./
RUN npm install --omit=dev
COPY sql ./sql
COPY src ./src
RUN mkdir -p /app/data && chown -R node:node /app
USER node
ENV PORT=8080 HOST=0.0.0.0
EXPOSE 8080
CMD ["node", "src/server.mjs"]
