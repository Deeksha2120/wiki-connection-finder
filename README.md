<h1 align="center">WikiLink</h1>
<p align="center"><strong>Six degrees of everything.</strong></p>
<p align="center">
  Pick two English Wikipedia articles and find a chain of links between them.<br>
  Watch the search explore topics, then inspect the Wikipedia evidence behind each hop.
</p>
<p align="center">
  <img alt="React and Vite" src="https://img.shields.io/badge/React%20%2B%20Vite-61DAFB?style=flat-square">
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-6DB33F?style=flat-square">
  <img alt="Gemini API" src="https://img.shields.io/badge/Gemini%20API-5B63D3?style=flat-square">
</p>
<p align="center"><strong><a href="https://wikilink-explore.vercel.app/">Try the live demo</a></strong></p>

| Landing page | Connection result |
| :---: | :---: |
| <img src="https://github.com/user-attachments/assets/f1fdc523-59c5-4cc8-8422-70e3b0f1cfa7" alt="WikiLink landing page with article search and example pairs" width="200" height="300" /> | <img src="https://github.com/user-attachments/assets/f0b8e34d-3b09-4343-81f2-af833ed6b5dd" alt="WikiLink result showing the connection graph and hop evidence" width="334" height="300" /> |

## Engineering highlights

- **Bounded breadth-first search (BFS)** expands one layer at a time, batches Wikipedia lookups, and tracks visited articles by canonical page ID.
- **LLM-guided traversal** uses Gemini rankings to spend more of the search budget on promising branches. The priority queue keeps lower-ranked and unranked links available if the first choices lead nowhere.
- **Grounded AI** starts from real hyperlinks extracted from Wikipedia prose. Gemini returns candidate indices, which the backend validates. The result can show the original excerpt alongside each generated explanation.
- **Real-time streaming** sends explored articles to the React UI over Server-Sent Events (SSE). Hop explanations load separately from the graph.
- **TTL-based caching** reuses Wikipedia prose links, validated rankings, and explanations in bounded 24-hour caches. Explanation entries are tied to directed links and their exact excerpts.
- **Graceful degradation** keeps search moving through real links if Gemini is unavailable. The Docker deployment limits concurrent streamed searches to two workers with no queue and can return `503` when busy.

## How search works

**Gemini helps decide what to explore first. Java builds the path.** The backend controls the graph, visited nodes, parent links, and stopping conditions. BFS gives the AI-guided strategy a level-order baseline.

| Strategy | Traversal | Default budget |
| --- | --- | --- |
| **Bounded BFS** | FIFO by depth. Fetches up to 50 titles per batch, follows MediaWiki pagination, and resolves redirects during expansion. | 6 hops, 100 expansions, 60 seconds |
| **AI-guided** | Priority queue favors the first five ranked candidates, followed by other ranked links and unranked links. A direct target match skips ranking. | 6 hops, 100 expansions, 5 minutes, 30 Gemini ranking calls |

The UI uses the AI-guided strategy. API callers can choose BFS by omitting `aiGuided` or setting it to `false`. See the [API reference](docs/API.md) for routes, response fields, and SSE events.

## Architecture

```mermaid
flowchart LR
    UI[React and Vite on Vercel] -->|Static assets| User[Browser]
    User -->|Direct REST and POST SSE| API[Spring Boot on Render]
    API --> BFS[Bounded BFS]
    API --> Guided[AI-guided traversal]
    API --> Explain[Hop explanations]
    API -->|Article search and descriptions| Wiki[English Wikipedia MediaWiki API]
    BFS -->|Batched outgoing links| Wiki
    Guided -->|Article HTML and prose links| Wiki
    Explain -->|Article HTML when needed| Wiki
    Guided -->|Rank candidate indices| Gemini[Gemini API]
    Explain -->|Summarize link excerpts| Gemini
    Guided --> Cache[(Process-local caches)]
    Explain --> Cache
```

The backend uses Spring MVC and `RestClient` for HTTP, Jackson for JSON, and jsoup to extract links and excerpts. Wikipedia requests have bounded rate-limit retries. Gemini ranking can switch models after a `429` or `503`. If a generated explanation is unavailable, the UI can still show the source excerpt.

## Run locally

Use JDK 21 and Node.js 20.19+ (20.x) or 22.12+. Set `GEMINI_API_KEY` in the backend environment to enable AI ranking and generated explanations. Run the two commands below in separate terminals from the repository root.

```powershell
# Backend
cd backend
.\mvnw.cmd spring-boot:run
```

```powershell
# Frontend
cd frontend
npm ci
npm run dev
```

Open [127.0.0.1:5173](http://127.0.0.1:5173). Vite proxies API calls to port 8080 when `VITE_API_BASE_URL` is unset. On macOS or Linux, use `./mvnw` in place of `.\mvnw.cmd`.

For verification, run `.\mvnw.cmd test` in `backend`, and `node --test` and `npm run build` in `frontend`.

## Deployment

| Service | Settings |
| --- | --- |
| **Vercel** | Vite preset, `frontend` root, `npm run build`, and `dist` output. Set `VITE_API_BASE_URL` to the Render origin. |
| **Render** | Build `backend/Dockerfile` with `backend` as the context. Set `GEMINI_API_KEY` at runtime and `WIKILINK_ALLOWED_ORIGINS` to the Vercel origin. Use `/api/health` for health checks. |

The browser connects directly to Render for REST and SSE. The Java 21 container runs as a non-root user with a 224 MiB JVM heap cap and listens on Render's `PORT`.

## Limitations and trade-offs

- **Path quality.** Search limits can stop traversal before a path is found. AI-guided results carry no shortest-path guarantee. BFS tracks incomplete Wikipedia responses, and deferred redirects can delay recognition of a shorter path through a destination alias.
- **Evidence coverage.** Prose filtering gives each candidate a better chance of having useful context, while excluding legitimate links in infoboxes, lists, and navigation. Generated explanations may miss nuance, so the original excerpt is available for inspection.
- **Latency and availability.** Caches are per process and clear on restart. Cold searches depend on Wikipedia and Gemini. In-flight calls and description enrichment can outlast the traversal budget, and a buffering intermediary can delay visible SSE updates.
