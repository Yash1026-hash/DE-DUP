# K Yashwanth MDM Core

An executive, brutalist MCP client for demonstrating master-data reconciliation into Golden Records.

## Architecture

- **MCP Server:** `k-yashwanth-mdm-core`, a Java engine exposing `ingest_payload`, `execute_reconciliation`, and `fetch_audit_lineage`.
- **MCP Client:** Static SPA in `index.html`, `styles.css`, and `app.js`.
- **Interaction:** Paste or drag dirty CSV, execute the pipeline, inspect Golden Records and audit lineage.

The frontend attempts to call `https://api.kychowdhary.me/mcp/tools/*`. If that MCP server is unavailable, it falls back to a local browser simulation that uses O(N) match-key hashing.

## Run Locally

```bash
python3 -m http.server 4173
```

Open `http://localhost:4173`.

## Deploy

This is a static site. Deploy the repository root to Vercel as a static project.
