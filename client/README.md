# Client — GraphRAG PR Reviewer dashboard

React 19 + TypeScript + Vite + Tailwind CSS v4 single-page app. It talks only to the Spring Boot
server in `../server` over its REST and SSE endpoints; it holds no secrets.

The app itself is scaffolded in **Phase 7** (Repositories + PR Reviews views, Dockerfile, compose
service) and extended in **Phase 8** (Codebase Chat over SSE, Dependency Visualizer). Planned layout:

```
client/
├── package.json, vite.config.ts, tsconfig.json, index.html
├── Dockerfile                 # build with Node, serve static files + proxy /api to the server
└── src/
    ├── main.tsx, App.tsx      # router + TanStack Query provider + layout
    ├── api/                   # typed fetch client, SSE reader, DTO types mirroring server records
    ├── components/            # badges, tables, layout, citation links
    ├── features/
    │   ├── repositories/      # index form, job polling, graph counts
    │   ├── reviews/           # filterable review list, comments, impacted components
    │   ├── chat/              # streaming chat + conversation list
    │   └── visualizer/        # react-force-graph-2d impacted subgraph
    └── test/                  # Vitest setup
```

Commands (from this folder, once Phase 7 exists): `npm install`, `npm run dev`, `npm run build`, `npm test`.
