# Contributing to Paperwork

Bug reports, focused changes, and examples of document workflows are welcome. Use the [issue tracker](https://github.com/AHzzql/pdf-workbench/issues) and include the version, platform, tool or route, and steps to reproduce. Use a synthetic or redacted PDF rather than uploading someone else's document or a credential.

Base changes on [`feature/stirling-pdf-tools`](https://github.com/AHzzql/pdf-workbench/tree/feature/stirling-pdf-tools). Keep changes to the stable Vue frontend separate from the PRESS frontend unless both need the same API update.

## Local checks

Use Java 25, Maven, and Node.js 24. From the repository root:

```bash
mvn -B -f backend/pom.xml test
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend-v2 ci
npm --prefix frontend-v2 run build
```

The default Maven suite does not require Docker or a local `.env`. For integration tests, use a separate Compose project with the test overlay and the default loopback test ports. The overlay publishes S3 only on the host's loopback address. Compose needs a nonempty `AI_API_KEY` to read the base file, but a placeholder suffices for this test project. From the repository root, with `.env` configured:

```bash
docker compose --env-file .env -p pdf-workbench-test -f compose.yml -f compose.test.yml up -d --wait postgres redis rabbitmq elasticsearch objects
docker compose --env-file .env -p pdf-workbench-test -f compose.yml -f compose.test.yml run --rm --no-deps objects-init
mvn -B -f backend/pom.xml -P integration test
docker compose --env-file .env -p pdf-workbench-test -f compose.yml -f compose.test.yml down --volumes
```

The last command removes only that test project's containers and disposable volumes. The complete suite exercises real PostgreSQL, Redis, RabbitMQ, Elasticsearch, and S3 services. Tests that use a live AI provider require separate configuration. For Vue changes, run `npm --prefix frontend test`. See the [desktop build guide](desktop/README.md) for executable checks.

Keep generated output, private configuration, and documents out of Git. Add a short changelog entry for user-visible changes.
