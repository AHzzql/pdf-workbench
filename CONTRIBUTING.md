# Contributing to Paperwork

Bug reports, focused changes, and examples of document workflows are welcome. Use the [issue tracker](https://github.com/AHzzql/pdf-workbench/issues) and include the version, platform, tool or route, and steps to reproduce. Use a synthetic or redacted PDF rather than uploading someone else's document or a credential.

Base changes on [`codex/feature-stirling-pdf-tools`](https://github.com/AHzzql/pdf-workbench/tree/codex/feature-stirling-pdf-tools). Keep changes to the stable Vue frontend separate from the PRESS frontend unless both need the same API update.

## Local checks

Use Java 21, Maven, and Node.js 24. From the repository root:

```bash
mvn -B -f backend/pom.xml -DskipTests package
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix frontend-v2 ci
npm --prefix frontend-v2 run build
```

For a backend behavior change, run the relevant Maven tests. For a Vue component change, run the corresponding frontend test with `npm --prefix frontend test`. Tests that use a live AI provider are optional and require separate configuration. Desktop changes should be checked from the final executable; see the [desktop build guide](desktop/README.md).

Keep generated output, private configuration, and documents out of Git. Add a short changelog entry for user-visible changes.
