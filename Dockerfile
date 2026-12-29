# One image: the phone bridge and the website. Run exactly one container: calls live in its memory.
FROM node:22-slim AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY bridge/sites /src/bridge/sites
COPY web/ ./
RUN npm run build

FROM python:3.13-slim
WORKDIR /app
COPY bridge/requirements.txt bridge/
RUN pip install --no-cache-dir -r bridge/requirements.txt && useradd --create-home halo && mkdir /data && chown halo /data
COPY bridge/ bridge/
COPY --from=web /src/web/dist web/dist
USER halo
ENV PYTHONUNBUFFERED=1 USAGE_FILE=/data/usage.json ACCOUNTS_FILE=/data/accounts.db PORT=8000
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=3s CMD python -c "import os,urllib.request as u; u.urlopen(f'http://127.0.0.1:{os.environ[\"PORT\"]}/healthz', timeout=2)"
# On shutdown the server lands every drone first, hence the generous grace period.
CMD ["sh", "-c", "exec uvicorn bridge.app:create_app --factory --host 0.0.0.0 --port $PORT --proxy-headers --forwarded-allow-ips '*' --ws-max-size 400000 --timeout-graceful-shutdown 5"]
