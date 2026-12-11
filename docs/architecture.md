# Architecture and deployment

Paperwork uses a shared API for its web workbench and Windows client. The Docker gateway serves the Vue build and proxies API calls to Spring Boot. The Electron client serves the Vue assets from the package and forwards API requests to the same local gateway. PRESS is a separate frontend and is not part of either package.

| Component | Responsibility |
| --- | --- |
| Vue and PDF.js | Document preview, page editing controls, and tool workflows |
| Spring Boot and PDFBox | PDF operations, sessions, and application APIs |
| LibreOffice Writer | DOCX-to-PDF conversion in the full application image |
| Stirling Office Convert | Rebuilds PDF text and tables as editable DOCX and carries over pictures, in the bounded PDF worker on Java 25. Scan images are preserved without OCR; PDF text notes become Word comments. |
| RabbitMQ and worker | Asynchronous document processing |
| PostgreSQL, Redis, Elasticsearch | Persistent records, sessions, and search data |
| SeaweedFS (S3 API) | Private file objects accessed by the application |

## Local service

The [quick start](../README.md#quick-start) runs the edition used by the desktop client at `127.0.0.1:5182`. Its Compose override has a separate project name, namespace, and data volumes from the legacy `5173` deployment. Use the same Compose project name and environment file for subsequent start or stop operations:

```bash
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml stop
```

The gateway binds to loopback. If you expose the service beyond loopback, use a TLS reverse proxy and leave middleware administration interfaces private. Set unique service credentials in your own untracked environment file.

## Compose configuration

| Deployment | Compose files, in order | Values file | Default host endpoint |
| --- | --- | --- | --- |
| Original | `compose.yml` | `.env` | `http://127.0.0.1:5173` |
| Desktop service | `compose.yml`, `compose.stirling.yml` | `.env.stirling.local` (pass with `--env-file`) | `http://127.0.0.1:5182` |

Compose reads the YAML to define services, images, ports and volumes. It substitutes the values used by the YAML from the shell or the selected environment file; shell variables take precedence. Containers see only the variables and settings passed to them by Compose. The local files hold middleware accounts and credentials, internal connections, and any host endpoints enabled for the deployment. `WORKBENCH_URL` and the other display URLs document where to connect; the port variables set the mappings. The isolated deployment does not publish middleware ports. Paperwork users are stored in the application database, not in the environment file.

Validate a configuration without exposing its values or starting services:

```bash
docker compose --env-file .env -f compose.yml config --quiet
docker compose --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml config --quiet
```

Use `docker compose up -d` with the same file selection to apply configuration changes. Restarting an existing container keeps its existing environment. For initialized data volumes, rotate credentials in the service as well as updating the environment file; bootstrap variables do not recreate existing accounts. The bundled Elasticsearch and Kibana use the `elastic` and `kibana_system` reserved users.

The gateway image copies `nginx.conf` into `/etc/nginx/conf.d/default.conf` at build time. It does not bind-mount that file, so the gateway's **Bind mounts** panel is empty. Rebuild the gateway image and recreate its container to apply Nginx changes. Database and object storage data use Docker-managed named volumes instead.

## Accounts and optional AI

Guests use a session-scoped workspace. Signing in switches to the account workspace without moving guest files or chats into it. The desktop client maintains its own session independently of browser sessions.

Ordinary PDF tools do not require an AI provider. When AI is configured and used, the backend sends text or requests to the configured model services. Keep their credentials on the backend and review the provider's data handling for your deployment.
