# Architecture and deployment

Paperwork uses a shared API for its web workbench and Windows client. The Docker gateway serves the Vue build and proxies API calls to Spring Boot. The Electron client serves the Vue assets from the package and forwards API requests to the same local gateway. PRESS is a separate frontend and is not part of either package.

| Component | Responsibility |
| --- | --- |
| Vue and PDF.js | Document preview, page editing controls, and tool workflows |
| Spring Boot and PDFBox | PDF operations, sessions, and application APIs |
| LibreOffice Writer | DOCX-to-PDF conversion in the full application image |
| RabbitMQ and worker | Asynchronous document processing |
| PostgreSQL, Redis, Elasticsearch | Persistent records, sessions, and search data |
| SeaweedFS (S3 API) | Private file objects accessed by the application |

## Local service

The [quick start](../README.md#quick-start) runs the edition used by the desktop client at `127.0.0.1:5182`. Its Compose override has a separate project name, namespace, and data volumes from the legacy `5173` deployment. Use the same Compose project name and environment file for subsequent start or stop operations:

```bash
docker compose -p pdf-workbench-stirling --env-file .env.stirling.local -f compose.yml -f compose.stirling.yml stop
```

The gateway binds to loopback. If you expose the service beyond loopback, use a TLS reverse proxy and leave middleware administration interfaces private. Set unique service credentials in your own untracked environment file.

## Accounts and optional AI

Guests use a session-scoped workspace. Signing in switches to the account workspace without moving guest files or chats into it. The desktop client maintains its own session independently of browser sessions.

Ordinary PDF tools do not require an AI provider. When AI is configured and used, the backend sends text or requests to the configured model services. Keep their credentials on the backend and review the provider's data handling for your deployment.
