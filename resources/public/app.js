const state = {
  events: [],
  filters: { source: "", level: "", type: "", limit: 100 },
  search: "",
  paused: false,
};

const $ = (id) => document.getElementById(id);

function escapeHtml(value) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#039;");
}

function levelClass(level) {
  return `level level-${escapeHtml(level)}`;
}

function fullTime(value) {
  if (!value) return "-";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function relTime(value) {
  if (!value) return "-";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  const diff = Date.now() - date.getTime();
  if (diff < 15000) return "just now";
  if (diff < 60000) return `${Math.round(diff / 1000)}s ago`;
  if (diff < 3600000) return `${Math.round(diff / 60000)}m ago`;
  if (diff < 86400000) return `${Math.round(diff / 3600000)}h ago`;
  return date.toLocaleString();
}

function setError(message) {
  const box = $("errorBox");
  if (!message) {
    box.classList.add("hidden");
    box.textContent = "";
    return;
  }
  box.textContent = message;
  box.classList.remove("hidden");
}

function queryString() {
  const params = new URLSearchParams();
  Object.entries(state.filters).forEach(([key, value]) => {
    if (value !== "" && value !== null && value !== undefined) params.set(key, value);
  });
  return params.toString();
}

function visibleEvents() {
  const query = state.search.trim().toLowerCase();
  if (!query) return state.events;
  return state.events.filter((event) =>
    [event.source, event.type, event.message, event.level, JSON.stringify(event.metadata ?? {})]
      .some((value) => String(value ?? "").toLowerCase().includes(query)));
}

function renderEvents() {
  const body = $("eventsBody");
  const events = visibleEvents();
  const suffix = state.search.trim() ? ` (of ${state.events.length})` : "";
  $("eventCountLabel").textContent = `${events.length} events${suffix}`;
  if (!events.length) {
    body.innerHTML = '<tr><td colspan="6" class="empty">No events match the current filters.</td></tr>';
    return;
  }
  body.innerHTML = events.map((event) => {
    const metadata = JSON.stringify(event.metadata ?? {}, null, 2);
    return `<tr>
      <td data-label="Time"><span title="${escapeHtml(fullTime(event.received_at))}">${escapeHtml(relTime(event.received_at))}</span></td>
      <td data-label="Level"><span class="${levelClass(event.level)}">${escapeHtml(event.level)}</span></td>
      <td data-label="Source">${escapeHtml(event.source)}</td>
      <td data-label="Type">${escapeHtml(event.type)}</td>
      <td data-label="Message">${escapeHtml(event.message)}</td>
      <td data-label="Metadata"><pre>${escapeHtml(metadata)}</pre></td>
    </tr>`;
  }).join("");
}

function renderList(id, rows, emptyText) {
  const node = $(id);
  if (!rows || !rows.length) {
    node.innerHTML = `<p class="empty small">${emptyText}</p>`;
    return;
  }
  node.innerHTML = rows.map((row) =>
    `<div class="metric-row"><span>${escapeHtml(row.name)}</span><strong>${escapeHtml(row.count)}</strong></div>`
  ).join("");
}

function renderLevels(rows) {
  const node = $("levelBreakdown");
  if (!rows || !rows.length) {
    node.innerHTML = '<p class="empty small">No level data yet.</p>';
    return;
  }
  const max = Math.max(...rows.map((row) => row.count), 1);
  node.innerHTML = rows.map((row) => {
    const width = Math.max(4, Math.round((row.count / max) * 100));
    return `<div class="bar"><div class="bar-head"><span>${escapeHtml(row.name)}</span><strong>${escapeHtml(row.count)}</strong></div><i data-width="${width}"></i></div>`;
  }).join("");
  node.querySelectorAll("i[data-width]").forEach((el) => {
    el.style.width = `${Number(el.dataset.width) || 0}%`;
  });
}

function renderSparkline(minutes) {
  const svg = $("sparkline");
  if (!svg || !minutes.length) return;
  const total = minutes.reduce((sum, minute) => sum + (minute.count || 0), 0);
  $("activityTotal").textContent = `${total} events`;
  const max = Math.max(...minutes.map((minute) => minute.count || 0), 1);
  const width = 600;
  const height = 72;
  const top = 6;
  const bottom = 4;
  const slot = width / minutes.length;
  const marks = minutes.map((minute, index) => {
    const count = minute.count || 0;
    const barHeight = count > 0 ? Math.max(3, Math.round((count / max) * (height - top - bottom))) : 0;
    const y = height - bottom - barHeight;
    const label = `${escapeHtml(minute.minute.slice(11))} · ${count} event${count === 1 ? "" : "s"}`;
    const bar = count > 0
      ? `<rect class="spark-bar" x="${(index * slot + 1).toFixed(1)}" y="${y}" width="${(slot - 2).toFixed(1)}" height="${barHeight}" rx="1.5"></rect>`
      : "";
    return `${bar}<rect class="spark-hit" data-label="${label}" x="${(index * slot).toFixed(1)}" y="0" width="${slot.toFixed(1)}" height="${height}"></rect>`;
  }).join("");
  svg.innerHTML = `<line class="spark-base" x1="0" y1="${height - bottom + 0.5}" x2="${width}" y2="${height - bottom + 0.5}"></line>${marks}`;
}

function setupSparkline() {
  const svg = $("sparkline");
  const tip = $("sparkTip");
  if (!svg || !tip) return;
  svg.addEventListener("pointerover", (pointerEvent) => {
    const hit = pointerEvent.target.closest(".spark-hit");
    if (!hit) return;
    tip.textContent = hit.dataset.label;
    tip.classList.remove("hidden");
    const wrap = svg.parentElement.getBoundingClientRect();
    const rect = hit.getBoundingClientRect();
    const x = rect.left - wrap.left + rect.width / 2;
    tip.style.left = `${Math.min(Math.max(x, 50), wrap.width - 50)}px`;
  });
  svg.addEventListener("pointerout", (pointerEvent) => {
    if (!pointerEvent.relatedTarget || !svg.contains(pointerEvent.relatedTarget)) {
      tip.classList.add("hidden");
    }
  });
}

function countLevel(rows, level) {
  const found = (rows || []).find((row) => row.name === level);
  return found ? found.count : 0;
}

async function loadEvents() {
  const res = await fetch(`/api/events?${queryString()}`);
  if (!res.ok) throw new Error(`Events request failed with ${res.status}`);
  const data = await res.json();
  state.events = data.events || [];
  renderEvents();
}

async function loadTimeline() {
  const res = await fetch("/api/events/timeline");
  if (!res.ok) throw new Error(`Timeline request failed with ${res.status}`);
  const data = await res.json();
  renderSparkline(data.minutes || []);
}

async function loadStats() {
  const res = await fetch("/api/events/stats");
  if (!res.ok) throw new Error(`Stats request failed with ${res.status}`);
  const stats = await res.json();
  $("statTotal").textContent = stats.total ?? 0;
  $("stat5").textContent = stats.last_5_minutes ?? 0;
  $("stat15").textContent = stats.last_15_minutes ?? 0;
  $("stat60").textContent = stats.last_60_minutes ?? 0;
  $("statWarnings").textContent = countLevel(stats.by_level, "warning");
  $("statErrors").textContent = countLevel(stats.by_level, "error") + countLevel(stats.by_level, "critical");
  $("statSources").textContent = (stats.top_sources || []).length;
  $("statLast").textContent = relTime(stats.last_event_at);
  renderLevels(stats.by_level);
  renderList("topSources", stats.top_sources, "No sources yet.");
  renderList("topTypes", stats.top_types, "No types yet.");
  $("lastRefresh").textContent = `Updated ${new Date().toLocaleTimeString()}`;
}

function updateExportLinks() {
  const json = $("exportJson");
  const csv = $("exportCsv");
  if (!json || !csv) return;
  const qs = queryString();
  json.href = `/api/events/export${qs ? `?${qs}` : ""}`;
  csv.href = `/api/events/export?format=csv${qs ? `&${qs}` : ""}`;
}

async function refreshAll() {
  try {
    setError("");
    await Promise.all([loadEvents(), loadStats(), loadTimeline()]);
    updateExportLinks();
  } catch (error) {
    setError(error.message);
  }
}

function readFilters() {
  state.filters = {
    source: $("filterSource").value.trim(),
    level: $("filterLevel").value,
    type: $("filterType").value.trim(),
    limit: Math.min(Math.max(Number($("filterLimit").value || 100), 1), 500),
  };
  state.search = $("filterSearch").value;
}

function setupFilters() {
  $("applyFilters").addEventListener("click", () => {
    readFilters();
    refreshAll();
  });
  $("clearFilters").addEventListener("click", () => {
    $("filterSource").value = "";
    $("filterLevel").value = "";
    $("filterType").value = "";
    $("filterSearch").value = "";
    $("filterLimit").value = 100;
    readFilters();
    refreshAll();
  });
  $("filterSearch").addEventListener("input", () => {
    state.search = $("filterSearch").value;
    renderEvents();
  });
}

function setupPause() {
  const button = $("togglePause");
  if (!button) return;
  button.addEventListener("click", () => {
    state.paused = !state.paused;
    button.textContent = state.paused ? "Resume" : "Pause";
    button.classList.toggle("paused", state.paused);
    if (!state.paused) refreshAll();
  });
}

function setupStream() {
  const status = $("streamStatus");
  if (!window.EventSource) {
    status.textContent = "Polling";
    status.className = "pill warning";
    setInterval(() => {
      if (!state.paused) refreshAll();
    }, 5000);
    return;
  }
  const source = new EventSource("/api/events/stream");
  source.onopen = () => {
    status.textContent = "Live";
    status.className = "pill live";
  };
  source.onerror = () => {
    status.textContent = "Reconnecting";
    status.className = "pill warning";
  };
  source.onmessage = (message) => {
    if (state.paused) return;
    try {
      const event = JSON.parse(message.data);
      if (event.event === "created") refreshAll();
    } catch (_) {
      refreshAll();
    }
  };
}

document.addEventListener("DOMContentLoaded", () => {
  if (!$("eventsBody")) return;
  setupFilters();
  setupPause();
  setupSparkline();
  refreshAll();
  setupStream();
  setInterval(() => {
    if (!state.paused) renderEvents();
  }, 30000);
  setInterval(() => {
    if (!state.paused) refreshAll();
  }, 60000);
});
