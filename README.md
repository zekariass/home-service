# home-service

Managed home-services platform, kept in a single repository.

| Folder | What it is | Stack |
|---|---|---|
| [`home-mobile/`](home-mobile/) | Customer mobile app | Expo, React Native, TypeScript |
| [`home-website/`](home-website/) | Customer website | Next.js |
| [`home-service-api/`](home-service-api/) | Backend REST API | Spring Boot, Java 25 |
| [`docs/`](docs/) | Design requirements and implementation plan | |

## Prerequisites

- Node.js 22 and npm
- JDK 25
- PostgreSQL and Redis, for the API

## Commands

Run these from the repository root.

| Command | Does |
|---|---|
| `npm run install:all` | Install mobile and website dependencies |
| `npm run mobile` | Start the Expo dev server |
| `npm run web` | Start the website dev server |
| `npm run web:build` | Build the website |
| `npm run web:lint` | Lint the website |
| `npm run api` | Run the API |
| `npm run api:test` | Run the API tests |
| `npm run api:build` | Package the API |

Each app manages its own dependencies and lockfile.
