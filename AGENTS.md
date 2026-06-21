# Project Rules

- Use Java 21.
- Build and test with `./mvnw clean verify`.
- Do not use Docker.
- Do not use Spring or Spring Boot.
- Keep every service independently runnable.
- Do not create direct compile-time dependencies between service modules.
- Shared DTOs, enums, contracts and constants belong in `common`.
- Do not hardcode ports, credentials, folder paths or URLs in Java source.
- Implement only the explicitly requested step.
- Prefer clear code suitable for explanation at a university defense.
- Run the complete Maven build after every change.
- Summarize changed files and verification results.
