# Client — GraphRAG PR Reviewer dashboard

React 19 + TypeScript + Vite + Tailwind CSS v4 single-page app. It talks only to the Spring Boot server
in `../server` through its REST and SSE endpoints and holds no secrets.

```
client/
├── package.json, vite.config.ts, tsconfig.json, index.html
├── Dockerfile, nginx.conf      # build with Node, serve with nginx, proxy /api (SSE unbuffered)
└── src/
    ├── main.tsx, App.tsx       # TanStack Query provider, hash router, layout
    ├── api/                    # typed fetch client, SSE reader, query hooks, DTO types mirroring server records
    ├── components/             # layout, badges, feedback states
    ├── features/
    │   ├── repositories/       # index form, job polling, graph counts
    │   ├── reviews/            # filterable review list, findings, impacted components
    │   ├── chat/               # SSE streaming chat, conversations, citation links
    │   └── visualizer/         # react-force-graph-2d impacted subgraph (lazy-loaded)
    └── test/                   # Vitest setup and helpers
```

## Commands

```bash
npm install          # .npmrc sets legacy-peer-deps (works around an npm 10 peer-resolution crash)
npm run dev          # http://localhost:5173, proxies /api to http://localhost:8080 (VITE_API_TARGET overrides)
npm run build        # type-check + production bundle in dist/
npm test             # Vitest (jsdom)
```

With Docker Compose the dashboard is served at http://localhost:3000.
