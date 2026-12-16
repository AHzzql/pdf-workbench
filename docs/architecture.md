# Architecture and deployment

Paperwork uses a shared API for its web workbench and Windows client. The Docker gateway serves the Vue build and proxies API calls to Spring Boot. The Electron client serves the Vue assets from the package and forwards API requests to the same local gateway.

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
| Desktop gateway | `compose.yml`, `compose.stirling.yml` | `.env.stirling.local` | `127.0.0.1:5182` |
| Desktop with local Java and admin access | Add `compose.demo.yml` last and `--profile admin` | `.env.stirling.local` | Same gateway and loopback service ports |
| Integration fixtures | `compose.yml`, `compose.test.yml` | `.env` | Separate test ports and volumes |

Compose injects container addresses through the base service definitions. Local Java uses the published loopback ports. The optional `backend/config/application-local.yml` imports the same desktop values as Java properties. Use one plain `KEY=value` per line, without surrounding quotes, escapes or variable interpolation. Shell overrides can change the effective settings. Keep the project name and all three files when recreating an installation with local Java access.

For a fresh development checkout, copy `backend/config/application-local.yml.example` to `backend/config/application-local.yml`. Start the desktop stack with the following file selection after building the images.

```bash
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml -f compose.demo.yml --profile admin config --quiet
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml -f compose.demo.yml --profile admin up -d --no-build --wait
```

Run `PdfWorkbenchApplication` from the repository or backend directory. The Vite development server on 5173 forwards requests to local Java on 8080. The gateway on 5182 always forwards to the container. Both use the same data. See [integration testing](../CONTRIBUTING.md#local-checks) for a separate test deployment.

Use `docker compose up -d` with the same file selection to apply configuration changes. Restarting an existing container keeps its existing environment. For initialized data volumes, rotate credentials in the service as well as updating the environment file; bootstrap variables do not recreate existing accounts. The bundled Elasticsearch and Kibana use the `elastic` and `kibana_system` reserved users.

The gateway image copies `nginx.conf` into `/etc/nginx/conf.d/default.conf` at build time. It does not bind-mount that file, so the gateway's **Bind mounts** panel is empty. Rebuild the gateway image and recreate its container to apply Nginx changes. Database and object storage data use Docker-managed named volumes instead.

## Accounts and optional AI

Guests use a session-scoped workspace. Signing in switches to the account workspace without moving guest files or chats into it. The desktop client maintains its own session independently of browser sessions.

Ordinary PDF tools do not require an AI provider. When AI is configured and used, the backend sends text or requests to the configured model services. Keep their credentials on the backend and review the provider's data handling for your deployment.
