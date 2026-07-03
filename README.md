# Customer Master-Data De-duplication

A core Java hackathon project for Customer Master Data Management. It groups records from multiple source systems by a normalized match key, selects one survivor per duplicate group, preserves merge provenance, and emits a de-duplicated customer record set.

## Brief Fit

- **Group records sharing a normalized match key:** `Map<String, List<CustomerRecord>> groupedByMatchKey`
- **Select a survivor per group:** completeness score prefers records with more usable fields.
- **Report duplicate clusters for review:** duplicate clusters include member IDs, merged IDs, source systems, confidence, and `reviewRequired`.
- **Produce a de-duplicated record set:** one survivor is emitted for each match key.

## Core Java Concepts

- `Map` groups customers by match key in O(N) time.
- `List` stores raw records, grouped records, duplicate clusters, and final survivors.
- `Set` preserves unique source-system provenance for every cluster.
- `Collections.sort` and `Comparator` make survivor/report ordering deterministic.

## Architecture

- **Core algorithm:** `server/CustomerDedupCore.java`, a plain Java collections implementation of the brief.
- **MCP Server:** `server/MdmMcpServer.java`, a runnable Java HTTP wrapper exposing `ingest_payload`, `execute_reconciliation`, `fetch_audit_lineage`, and `fetch_duplicate_clusters`.
- **MCP Client:** Static SPA in `index.html`, `styles.css`, and `app.js`.
- **Interaction:** Paste or drag dirty CSV, execute the pipeline, inspect Golden Records and audit lineage.

When served from `localhost`, the frontend attempts to call `http://localhost:8080/mcp/tools/*`.
When deployed, it attempts `https://api.kychowdhary.me/mcp/tools/*`.
You can point the UI at any compatible backend with `?api=https://your-host/mcp/tools`.
If the MCP server is unavailable, the UI falls back to a local browser simulation that uses O(N) match-key hashing.

## Run Locally

Start the Java MCP backend with a JDK:

```bash
javac server/CustomerDedupCore.java server/MdmMcpServer.java
java server.MdmMcpServer 8080
```

Then start the static frontend:

```bash
python3 -m http.server 4173
```

Open `http://localhost:4173`.

The backend exposes:

- `GET /health`
- `POST /mcp/tools/ingest_payload`
- `POST /mcp/tools/execute_reconciliation`
- `POST /mcp/tools/fetch_audit_lineage`
- `POST /mcp/tools/fetch_duplicate_clusters`

## Algorithm

1. Normalize each record into a match key using phone digits first, then email identity, then normalized name.
2. Insert each record into a `Map<String, List<Record>>`.
3. For each map entry, score records by field completeness and choose the highest-scoring survivor.
4. Emit duplicate clusters with merged IDs and source-system provenance.
5. Flag lower-confidence clusters for human review.
6. Return one survivor per match key as the Golden Record set.

## Deploy

Recommended domain setup when `kychowdhary.me` already hosts your portfolio:

- Portfolio: `https://kychowdhary.me`
- MDM demo frontend: `https://mdm.kychowdhary.me`
- Java API backend: `https://api.kychowdhary.me/mcp/tools`

### Frontend on Vercel

1. Push this project to GitHub.
2. Import the repository into Vercel as a static project.
3. Use the project root as the Vercel root directory.
4. Leave build command empty.
5. Leave output directory empty.
6. Add the custom domain `mdm.kychowdhary.me` in the Vercel project settings.
7. In your domain DNS, add the record Vercel asks for, usually a `CNAME` from `mdm` to Vercel.

The included `vercel.json` keeps the static deployment simple and adds basic security headers.

### Backend Domain

Deploy the Java server to a Java host and point `api.kychowdhary.me` to it. The frontend already calls:

```text
https://api.kychowdhary.me/mcp/tools
```

For a temporary demo backend, open the frontend with:

```text
https://mdm.kychowdhary.me?api=https://your-temporary-api-host/mcp/tools
```

If the backend is offline, the UI still works through the local browser simulation.
