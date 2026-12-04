# WikiLink API

[Back to the project README](../README.md)

Application routes use the `/api/wiki-con-finder` prefix. POST bodies are JSON.

## Endpoints

| Method and route | Request | Response |
| --- | --- | --- |
| `GET /articles/search` | `q` and optional `limit` (default 5, range 1–20) | `{ "results": [...] }` containing `pageId`, `title`, nullable `description`, and `url` |
| `POST /articles/resolve` | `{ "titles": ["Octopus", "Jazz"] }` (1–20 titles) | Object keyed by requested title, with article summaries for resolved entries |
| `GET /articles/{pageId}/links` | Positive Wikipedia page ID | `pageId`, `title`, `links` with one `title` per entry, and `truncated` |
| `POST /connections` | `sourcePageId`, `targetPageId`, optional `aiGuided` | Connection result |
| `POST /connections/stream` | Same body as `/connections` | `text/event-stream` with live progress and terminal result or error |
| `POST /connections/explain` | `{ "pageIds": [...] }` in path order | `{ "explanations": [...] }` with `fromPageId`, `toPageId`, `explanation`, `evidence`, and `sourceUrl` per hop |
| `POST /rank` | `sourcePageId`, `targetPageId` | Source and target IDs and titles, `directLink`, `rankedCandidates` with `rank` and `title`, `outgoingLinksTruncated`, and `metrics` with `totalCandidates`, `geminiCallCount`, `geminiLatencyMs`, and `totalLatencyMs` |
| `GET /api/health` (outside the prefix) | None | `{ "status": "UP" }` |

## Connection result

A connection result includes `status` (`FOUND`, `LIMIT_REACHED`, or `NOT_FOUND`), nullable `limitReason`, ordered `path` entries with `pageId`, `title`, and nullable `description`, nullable `degrees` (hop count), `expandedArticles`, and `shortestPathGuaranteed`. Limit reasons are `TIME_LIMIT`, `EXPANSION_LIMIT`, `DEPTH_LIMIT`, and `INCOMPLETE_DATA`. Explanations and evidence may be null independently.

## Server-Sent Events

Send the same JSON body as `POST /connections` and request `Accept: text/event-stream`. The client reads named events with JSON in their `data` fields. The stream ends after `SEARCH_COMPLETED` or `SEARCH_ERROR`. Request validation can fail with an HTTP error before the stream opens.

| SSE event | JSON payload |
| --- | --- |
| `ARTICLE_EXPLORED` | `{ "title": "…", "expandedArticles": 4 }` |
| `SEARCH_COMPLETED` | Same connection result as `POST /connections` |
| `SEARCH_ERROR` | `{ "detail": "…" }` with a public-safe message |

```text
event: ARTICLE_EXPLORED
data: {"title":"Octopus","expandedArticles":1}

```
