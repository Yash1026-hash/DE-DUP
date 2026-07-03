const apiParam = new URLSearchParams(window.location.search).get("api");
const API_BASE =
  apiParam ||
  window.MDM_API_BASE ||
  (["localhost", "127.0.0.1"].includes(window.location.hostname)
    ? "http://localhost:8080/mcp/tools"
    : "https://api.kychowdhary.me/mcp/tools");

const dirtySamples = [
  "id,name,email,phone,source,updated_at",
  "L-001,K Yashwanth,yash@legacy.example,555-0199,Legacy_DB,2025-11-01",
  "CRM-889,K Yashwanth,k.yashwanth@corp.example,(555) 0199,Salesforce,2026-01-19",
  "ERP-77,K Yashwanth,yash@legacy.example,+1 555 0199,SAP,2025-12-21",
  "L-002,Asha Rao,asha.rao@example.com,555-0142,Legacy_DB,2025-09-12",
  "CRM-552,A. Rao,asha.rao@example.com,(555)0142,HubSpot,2026-02-10",
  "ERP-19,Dev Mehta,dev.m@corp.example,555-0108,SAP,2025-08-24",
  "CRM-120,Deven Mehta,dev.m@corp.example,+1 555 0108,Salesforce,2026-03-02",
  "L-441,Nira Shah,nira@legacy.example,555-0188,Legacy_DB,2024-12-17",
  "CRM-301,Neeraj Kulkarni,neeraj.k@corp.example,555-0165,Salesforce,2026-02-14",
  "ERP-301,N Kulkarni,neeraj.k@corp.example,+1 555 0165,SAP,2025-10-30",
  "WEB-091,Meera Iyer,meera.iyer@example.com,555-0133,Web_Form,2026-01-03",
  "CRM-777,M. Iyer,meera.iyer@example.com,(555) 0133,Salesforce,2026-02-28",
  "L-808,Rohan Sen,rohan.sen@legacy.example,555-0127,Legacy_DB,2025-07-11",
  "ERP-808,Rohan S,rohan.sen@corp.example,+1 555 0127,SAP,2025-12-18",
  "CRM-808,Rohan Sen,rohan.sen@corp.example,(555)0127,Salesforce,2026-03-18",
  "WEB-212,Isha Menon,isha.menon@example.com,555-0171,Web_Form,2026-02-06",
  "CRM-415,I. Menon,isha.menon@example.com,+1 555 0171,HubSpot,2026-03-01",
  "L-616,Arjun Patel,arjun.patel@example.com,555-0154,Legacy_DB,2025-06-20",
  "CRM-990,Tara Singh,tara.singh@example.com,555-0112,Salesforce,2026-01-22",
  "ERP-440,Vikram Jain,v.jain@example.com,555-0191,SAP,2025-09-09",
  "SUP-700,Farah Khan,farah.khan@example.com,555-0184,SupportDesk,2026-02-19"
].join("\n");

const terminalFrames = [
  "K Yashwanth | 555-0199 | Legacy_DB",
  "K Yashwanth | (555) 0199 | Salesforce",
  "K Yashwanth | +1 555 0199 | SAP",
  "match key found: phone:5550199 -> 3 source rows",
  "{\"survivorId\":\"CRM-889\",\"entity\":\"K Yashwanth\",\"mergedIds\":[\"L-001\",\"ERP-77\"]}"
];

const els = {
  terminal: document.querySelector("#terminal-output"),
  terminalStrip: document.querySelector(".terminal-strip"),
  heroStatus: document.querySelector("#hero-status"),
  heroRawCount: document.querySelector("#hero-raw-count"),
  heroMergeCount: document.querySelector("#hero-merge-count"),
  dropZone: document.querySelector("#drop-zone"),
  input: document.querySelector("#payload-input"),
  upload: document.querySelector("#csv-upload"),
  sampleButton: document.querySelector("#sample-button"),
  executeButton: document.querySelector("#execute-button"),
  exportGoldenButton: document.querySelector("#export-golden-button"),
  exportAuditButton: document.querySelector("#export-audit-button"),
  fileStatus: document.querySelector("#file-status"),
  rawOutput: document.querySelector("#raw-output"),
  goldenOutput: document.querySelector("#golden-output"),
  lineageOutput: document.querySelector("#lineage-output"),
  inputCount: document.querySelector("#input-count"),
  outputCount: document.querySelector("#output-count"),
  summaryBefore: document.querySelector("#summary-before"),
  summaryDuplicates: document.querySelector("#summary-duplicates"),
  summaryAfter: document.querySelector("#summary-after"),
  ingestMetric: document.querySelector("#ingest-metric"),
  collapsedMetric: document.querySelector("#collapsed-metric"),
  timeMetric: document.querySelector("#time-metric"),
  modeMetric: document.querySelector("#mode-metric")
};

let terminalIndex = 0;
let lastLineage = {};
let lastGoldenRecords = [];
const heroStates = ["MATCHING", "SCORING", "MERGING", "AUDIT READY"];

setInterval(() => {
  terminalIndex = (terminalIndex + 1) % terminalFrames.length;
  els.terminal.textContent = terminalFrames[terminalIndex];
  els.terminalStrip.classList.toggle("is-clean", terminalIndex === terminalFrames.length - 1);
  els.heroStatus.textContent = heroStates[terminalIndex % heroStates.length];
}, 920);

els.sampleButton.addEventListener("click", () => {
  els.input.value = dirtySamples;
  els.fileStatus.textContent = "Example dataset loaded: 21 rows.";
  syncInputState();
  els.input.focus();
});

els.input.addEventListener("input", syncInputState);
els.upload.addEventListener("change", handleFileSelection);
els.executeButton.addEventListener("click", () => handleMDMExecution(els.input.value));
els.exportGoldenButton.addEventListener("click", () => {
  downloadText("golden-records.csv", toCsv(lastGoldenRecords), "text/csv");
});
els.exportAuditButton.addEventListener("click", () => {
  downloadText("audit-lineage.json", JSON.stringify(lastLineage, null, 2), "application/json");
});

["dragenter", "dragover"].forEach((eventName) => {
  els.dropZone.addEventListener(eventName, (event) => {
    event.preventDefault();
    els.dropZone.classList.add("is-dragging");
  });
});

["dragleave", "drop"].forEach((eventName) => {
  els.dropZone.addEventListener(eventName, (event) => {
    event.preventDefault();
    els.dropZone.classList.remove("is-dragging");
  });
});

els.dropZone.addEventListener("drop", async (event) => {
  const file = event.dataTransfer.files[0];
  if (!file) return;
  await loadCsvFile(file);
});

async function handleFileSelection(event) {
  const file = event.target.files[0];
  if (!file) return;
  await loadCsvFile(file);
}

async function loadCsvFile(file) {
  if (!file.name.toLowerCase().endsWith(".csv") && file.type !== "text/csv") {
    els.fileStatus.textContent = "That file does not look like a CSV. Please choose a .csv file.";
    return;
  }

  els.input.value = await file.text();
  els.fileStatus.textContent = `Loaded ${file.name}.`;
  syncInputState();
  els.input.focus();
}

function syncInputState() {
  const hasPayload = els.input.value.trim().length > 0;
  els.dropZone.classList.toggle("is-active", hasPayload);
  els.executeButton.disabled = !hasPayload;
  if (!hasPayload) els.fileStatus.textContent = "No CSV selected.";
}

async function handleMDMExecution(rawText) {
  document.body.classList.add("processing");
  els.executeButton.disabled = true;
  els.executeButton.textContent = "MATCHING RECORDS";

  const startTime = performance.now();
  const rawRows = parseRows(rawText);
  const validation = validatePayload(rawText, rawRows);
  renderInput(rawRows);

  if (validation.messages.length) {
    els.fileStatus.textContent = validation.messages.join(" ");
  }
  if (validation.fatal) {
    lastGoldenRecords = [];
    lastLineage = {};
    renderGoldenRecords([]);
    renderLineage({});
    renderTelemetry({
      rawCount: rawRows.length,
      survivorCount: 0,
      collapsedCount: 0,
      executionTime: performance.now() - startTime,
      mode: "VALIDATION_ERROR"
    });
    document.body.classList.remove("processing");
    els.executeButton.disabled = false;
    els.executeButton.textContent = "RUN RECONCILIATION";
    return;
  }

  let goldenRecords;
  let mode = "REMOTE_MCP";

  try {
    const jobRes = await fetch(`${API_BASE}/ingest_payload`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ payload: rawText })
    });
    if (!jobRes.ok) throw new Error("ingest_payload failed");
    const { jobId, warnings = [] } = await jobRes.json();
    if (warnings.length) {
      els.fileStatus.textContent = warnings.join(" ");
    }

    const reconcileRes = await fetch(`${API_BASE}/execute_reconciliation`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ jobId })
    });
    if (!reconcileRes.ok) throw new Error("execute_reconciliation failed");
    goldenRecords = await reconcileRes.json();
    lastLineage = await fetchLineage(jobId);
  } catch (error) {
    mode = "LOCAL_SIMULATION";
    const result = reconcileLocally(rawRows);
    goldenRecords = result.goldenRecords;
    lastLineage = result.lineage;
  }

  const executionTime = performance.now() - startTime;
  lastGoldenRecords = goldenRecords;
  renderGoldenRecords(goldenRecords);
  renderLineage(lastLineage);
  renderTelemetry({
    rawCount: rawRows.length,
    survivorCount: goldenRecords.length,
    collapsedCount: Math.max(rawRows.length - goldenRecords.length, 0),
    executionTime,
    mode
  });

  document.body.classList.remove("processing");
  els.executeButton.disabled = false;
  els.executeButton.textContent = "RUN RECONCILIATION";
}

async function fetchLineage(jobId) {
  const lineageRes = await fetch(`${API_BASE}/fetch_audit_lineage`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ jobId })
  });
  if (!lineageRes.ok) return {};
  return lineageRes.json();
}

function parseRows(rawText) {
  const lines = rawText
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);

  if (!lines.length) return [];

  const firstLine = splitCsvLine(lines[0]);
  const hasHeader = firstLine.some((cell) => ["id", "name", "email", "phone", "source"].includes(cell.toLowerCase()));
  const headers = hasHeader ? firstLine.map(normalizeHeader) : ["id", "name", "email", "phone", "source", "updated_at"];
  const dataLines = hasHeader ? lines.slice(1) : lines;

  return dataLines.map((line, index) => {
    const values = splitCsvLine(line);
    const row = {};
    headers.forEach((header, headerIndex) => {
      row[header] = values[headerIndex] || "";
    });
    row.id = row.id || `ROW-${String(index + 1).padStart(3, "0")}`;
    row.name = row.name || values[1] || values[0] || "Unknown Entity";
    row.email = row.email || "";
    row.phone = row.phone || "";
    row.source = row.source || "Unlabeled_Source";
    return row;
  });
}

function splitCsvLine(line) {
  return line
    .split(/,(?=(?:(?:[^"]*"){2})*[^"]*$)/)
    .map((cell) => cell.replace(/^"|"$/g, "").trim());
}

function normalizeHeader(header) {
  return header.toLowerCase().trim().replace(/[^a-z0-9]+/g, "_").replace(/^_|_$/g, "");
}

function validatePayload(rawText, rows) {
  const messages = [];
  const lines = rawText
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean);

  if (!lines.length) {
    return { fatal: true, messages: ["CSV payload is empty."] };
  }

  const headers = splitCsvLine(lines[0]).map(normalizeHeader);
  const requiredHeaders = ["id", "name", "email", "phone", "source"];
  const hasHeader = headers.some((header) => requiredHeaders.includes(header));
  if (!hasHeader) {
    messages.push("No header row detected; using default column order.");
  } else {
    const missing = requiredHeaders.filter((header) => !headers.includes(header));
    if (missing.length) {
      return {
        fatal: true,
        messages: [`Missing required column${missing.length > 1 ? "s" : ""}: ${missing.join(", ")}.`]
      };
    }
  }

  if (!rows.length) {
    return { fatal: true, messages: ["No usable data rows were found."] };
  }

  const malformed = [];
  rows.forEach((row, index) => {
    if (row.email && !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(row.email)) {
      malformed.push(`row ${index + 1} email`);
    }
    if (row.phone && String(row.phone).replace(/\D/g, "").length < 7) {
      malformed.push(`row ${index + 1} phone`);
    }
  });
  if (malformed.length) {
    messages.push(`Validation warning: check ${malformed.slice(0, 5).join(", ")}${malformed.length > 5 ? "..." : ""}.`);
  }

  return { fatal: false, messages };
}

function reconcileLocally(rows) {
  const buckets = new Map();

  rows.forEach((row) => {
    const key = buildMatchKey(row);
    if (!buckets.has(key)) buckets.set(key, []);
    buckets.get(key).push(row);
  });

  const goldenRecords = [];
  const lineage = {};

  buckets.forEach((bucket) => {
    const survivor = chooseSurvivor(bucket);
    const deprecatedIds = bucket.filter((row) => row.id !== survivor.id).map((row) => row.id);
    const confidence = bucket.length > 1 ? Math.min(0.99, 0.82 + bucket.length * 0.05) : 0.73;

    goldenRecords.push({
      survivorId: survivor.id,
      goldenName: bestValue(bucket, "name"),
      email: bestValue(bucket, "email"),
      phone: bestValue(bucket, "phone"),
      sourceAuthority: survivor.source,
      deprecatedIds,
      confidence: Number(confidence.toFixed(2))
    });

    lineage[survivor.id] = {
      survivorId: survivor.id,
      survivorName: bestValue(bucket, "name"),
      collapsedIds: deprecatedIds,
      contributingSources: [...new Set(bucket.map((row) => row.source).filter(Boolean))],
      matchKey: buildMatchKey(survivor)
    };
  });

  return {
    goldenRecords: goldenRecords.sort((a, b) => b.confidence - a.confidence),
    lineage
  };
}

function buildMatchKey(row) {
  const emailStem = String(row.email || "").split("@")[0].replace(/[^a-z0-9]/gi, "").toLowerCase();
  const phoneDigits = String(row.phone || "").replace(/\D/g, "").slice(-7);
  const nameStem = String(row.name || "")
    .toLowerCase()
    .replace(/[^a-z0-9 ]/g, "")
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .join("");
  return phoneDigits ? `phone:${phoneDigits}` : emailStem || `name:${nameStem}`;
}

function chooseSurvivor(bucket) {
  return [...bucket].sort((a, b) => scoreRow(b) - scoreRow(a))[0];
}

function scoreRow(row) {
  const sourceRank = { Salesforce: 5, SAP: 4, HubSpot: 3, SupportDesk: 2, Web_Form: 2, Legacy_DB: 1 };
  return (
    (sourceRank[row.source] || 0) * 10 +
    String(row.email || "").length +
    String(row.phone || "").replace(/\D/g, "").length +
    String(row.name || "").length
  );
}

function bestValue(bucket, field) {
  return chooseSurvivor(bucket)[field] || bucket.find((row) => row[field])?.[field] || "";
}

function renderInput(rows) {
  els.rawOutput.textContent = rows.map((row) => JSON.stringify(row)).join("\n") || "No rows parsed.";
  els.inputCount.textContent = `${rows.length} ROWS`;
}

function renderGoldenRecords(records) {
  els.goldenOutput.innerHTML = "";
  els.exportGoldenButton.disabled = !records.length;
  if (!records.length) {
    els.goldenOutput.textContent = "No Golden Records produced.";
    els.outputCount.textContent = "0 SURVIVORS";
    return;
  }

  records.forEach((record) => {
    const item = document.createElement("article");
    item.className = "record-card";
    item.innerHTML = `
      <div class="record-card-head">
        <span>${escapeHtml(record.survivorId)}</span>
        <strong>${escapeHtml(record.goldenName)}</strong>
      </div>
      <dl class="record-fields">
        <div><dt>Email</dt><dd>${escapeHtml(record.email || "Not supplied")}</dd></div>
        <div><dt>Phone</dt><dd>${escapeHtml(record.phone || "Not supplied")}</dd></div>
        <div><dt>Source of truth</dt><dd>${escapeHtml(record.sourceAuthority || "Unknown")}</dd></div>
        <div><dt>Confidence</dt><dd>${Math.round((record.confidence || 0) * 100)}%</dd></div>
      </dl>
      <p class="merge-note">${formatMergeNote(record)}</p>
    `;
    els.goldenOutput.appendChild(item);
  });
  els.outputCount.textContent = `${records.length} SURVIVORS`;
}

function renderLineage(lineage) {
  els.lineageOutput.innerHTML = "";
  const entries = Object.values(lineage);
  els.exportAuditButton.disabled = !entries.length;
  if (!entries.length) {
    els.lineageOutput.textContent = "No lineage map yet.";
    return;
  }

  entries.forEach((entry) => {
    const card = document.createElement("article");
    card.className = "lineage-card";
    card.innerHTML = `
      <div class="lineage-card-head">
        <span>Final record</span>
        <strong>${escapeHtml(entry.survivorName || entry.survivorId)}</strong>
        <em>${escapeHtml(entry.survivorId)}</em>
      </div>
      <div class="lineage-plain-grid">
        <div>
          <span>Merged from</span>
          <strong>${formatCollapsedIds(entry)}</strong>
        </div>
        <div>
          <span>Why</span>
          <strong>${formatMatchReason(entry)}</strong>
        </div>
        <div>
          <span>Systems checked</span>
          <strong>${formatSources(entry)}</strong>
        </div>
        <div>
          <span>Review</span>
          <strong>${formatReviewStatus(entry)}</strong>
        </div>
      </div>
    `;
    els.lineageOutput.appendChild(card);
  });
}

function renderTelemetry({ rawCount, survivorCount, collapsedCount, executionTime, mode }) {
  els.summaryBefore.textContent = `${rawCount.toLocaleString()} records`;
  els.summaryDuplicates.textContent = `${collapsedCount.toLocaleString()} collapsed`;
  els.summaryAfter.textContent = `${survivorCount.toLocaleString()} Golden Records`;
  els.heroRawCount.textContent = rawCount.toLocaleString();
  els.heroMergeCount.textContent = collapsedCount.toLocaleString();
  els.ingestMetric.textContent = `RAW_INGEST: ${rawCount.toLocaleString()} ROWS`;
  els.collapsedMetric.textContent = `DUPLICATES_COLLAPSED: ${collapsedCount.toLocaleString()}`;
  els.timeMetric.textContent = `EXECUTION_TIME: ${executionTime.toFixed(2)}ms`;
  els.modeMetric.textContent = `MODE: ${mode}`;
}

function formatMergeNote(record) {
  if (!record.deprecatedIds?.length) {
    return "No duplicates were found for this entity.";
  }
  return `Merged duplicate IDs ${record.deprecatedIds.join(", ")} into survivor ${record.survivorId}.`;
}

function formatLineage(entry) {
  const collapsed = entry.collapsedIds?.length ? entry.collapsedIds.join(", ") : "none";
  const sources = entry.contributingSources?.length ? entry.contributingSources.join(", ") : "unknown source";
  return `Collapsed IDs: ${collapsed}. Sources checked: ${sources}. Match key: ${entry.matchKey}.`;
}

function formatCollapsedIds(entry) {
  if (!entry.collapsedIds?.length) return "No duplicates found";
  return entry.collapsedIds.join(", ");
}

function formatMatchReason(entry) {
  if (!entry.collapsedIds?.length) return "No duplicate matched this record";
  const matchKey = entry.matchKey;
  if (!matchKey) return "Not enough matching data";
  if (matchKey.startsWith("phone:")) {
    return `Same phone ending in ${matchKey.replace("phone:", "")}`;
  }
  if (matchKey.startsWith("name:")) {
    return "Same normalized name";
  }
  return "Same email identity";
}

function formatSources(entry) {
  if (!entry.contributingSources?.length) return "Unknown";
  return entry.contributingSources.join(", ");
}

function formatReviewStatus(entry) {
  if (!entry.collapsedIds?.length) return "Not a duplicate cluster";
  if (entry.reviewRequired) return `Review (${Math.round((entry.confidence || 0) * 100)}%)`;
  return `Auto merge (${Math.round((entry.confidence || 0) * 100)}%)`;
}

function escapeHtml(value) {
  return String(value)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#039;");
}

function toCsv(records) {
  const headers = ["survivorId", "goldenName", "email", "phone", "sourceAuthority", "deprecatedIds", "confidence"];
  const rows = records.map((record) =>
    headers.map((header) => csvCell(Array.isArray(record[header]) ? record[header].join("|") : record[header] || "")).join(",")
  );
  return [headers.join(","), ...rows].join("\n");
}

function csvCell(value) {
  const text = String(value);
  return /[",\n]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
}

function downloadText(filename, text, mimeType) {
  const blob = new Blob([text], { type: `${mimeType};charset=utf-8` });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}
