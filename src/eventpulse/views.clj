(ns eventpulse.views)

(def site "https://clojure.micutu.com")

(defn- search-metadata
  "What search engines and link previews show. A page without a public path stays out of them."
  [title {:keys [path description]}]
  (if path
    (str "<meta name=\"description\" content=\"" description "\">"
         "<link rel=\"canonical\" href=\"" site path "\">"
         "<meta property=\"og:type\" content=\"website\">"
         "<meta property=\"og:site_name\" content=\"Clojure EventPulse\">"
         "<meta property=\"og:title\" content=\"" title "\">"
         "<meta property=\"og:description\" content=\"" description "\">"
         "<meta property=\"og:url\" content=\"" site path "\">"
         "<meta name=\"twitter:card\" content=\"summary\">")
    "<meta name=\"robots\" content=\"noindex\">"))

(defn layout [title page body]
  (str "<!doctype html><html lang=\"en\"><head>"
       "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
       "<title>" title "</title>"
       (search-metadata title page)
       "<link rel=\"icon\" href=\"/favicon.svg\" type=\"image/svg+xml\">"
       "<link rel=\"stylesheet\" href=\"/styles.css?v=20260720-1\">"
       "<script src=\"/theme.js?v=20260720-1\"></script>"
       "</head><body>" body "<script src=\"/app.js?v=20260720-1\"></script></body></html>"))

(def theme-button
  "<button id=\"themeToggle\" class=\"nav-btn\" type=\"button\">Theme</button>")

(defn- logout-form [csrf]
  (str "<form method=\"post\" action=\"/logout\" class=\"nav-form\">"
       "<input type=\"hidden\" name=\"csrf\" value=\"" csrf "\">"
       "<button type=\"submit\">Logout</button></form>"))

(defn dashboard [admin-csrf]
  (let [authenticated? (some? admin-csrf)]
    (layout
     "Clojure EventPulse: live event stream inspector"
     {:path "/" :description "Watch JSON events from servers arrive live, filter them by source, level and type, and see simple statistics. Visitors see demo data."}
     (str
      "<main class=\"shell\">"
      "<header class=\"topbar\"><div><p class=\"eyebrow\">Clojure Event Stream Inspector</p>"
      "<h1>Clojure EventPulse</h1></div><nav><a href=\"/docs\">Docs</a><a href=\"/privacy\">Privacy</a><a href=\"/health\">Health</a>"
      (if authenticated?
        (logout-form admin-csrf)
        "<a href=\"/login\">Admin login</a>")
      theme-button
      "</nav></header>"
      (if authenticated?
      "<section class=\"auth-banner admin\"><strong>Admin mode</strong><span>Real event data is visible in this session.</span></section>"
      "<section class=\"auth-banner demo\"><strong>Public demo mode</strong><span>Showing mock data. Real VPS events require admin login.</span></section>")
    "<section class=\"status-line\"><span id=\"streamStatus\" class=\"pill muted\">Connecting</span><span id=\"lastRefresh\">Loading dashboard data</span><button id=\"togglePause\" class=\"secondary mini\" type=\"button\">Pause</button></section>"
    "<section class=\"cards\" aria-label=\"Event summary\">"
    "<article><span>Total</span><strong id=\"statTotal\">0</strong></article>"
    "<article><span>Last 5m</span><strong id=\"stat5\">0</strong></article>"
    "<article><span>Last 15m</span><strong id=\"stat15\">0</strong></article>"
    "<article><span>Last 60m</span><strong id=\"stat60\">0</strong></article>"
    "<article><span>Warnings</span><strong id=\"statWarnings\">0</strong></article>"
    "<article><span>Errors</span><strong id=\"statErrors\">0</strong></article>"
    "<article><span>Sources</span><strong id=\"statSources\">0</strong></article>"
    "<article><span>Last event</span><strong id=\"statLast\">-</strong></article>"
    "</section>"
    "<section class=\"panel activity\"><div class=\"panel-head\"><h2>Activity &middot; last 60 min</h2><span id=\"activityTotal\">0 events</span></div>"
    "<div class=\"spark-wrap\"><svg id=\"sparkline\" viewBox=\"0 0 600 72\" preserveAspectRatio=\"none\" role=\"img\" aria-label=\"Events per minute over the last hour\"></svg><div id=\"sparkTip\" class=\"spark-tip hidden\"></div></div></section>"
    "<section class=\"panel filters\"><div><label>Source<input id=\"filterSource\" placeholder=\"any source\"></label></div>"
    "<div><label>Level<select id=\"filterLevel\"><option value=\"\">any level</option><option>debug</option><option>info</option><option>warning</option><option>error</option><option>critical</option></select></label></div>"
    "<div><label>Type<input id=\"filterType\" placeholder=\"any type\"></label></div>"
    "<div><label>Search<input id=\"filterSearch\" placeholder=\"text in any field\"></label></div>"
    "<div><label>Limit<input id=\"filterLimit\" type=\"number\" min=\"1\" max=\"500\" value=\"100\"></label></div>"
    "<button id=\"applyFilters\">Apply</button><button id=\"clearFilters\" class=\"secondary\">Clear</button></section>"
    "<section class=\"grid\">"
    "<article class=\"panel\"><div class=\"panel-head\"><h2>Live event stream</h2><span class=\"head-tools\">"
    (when authenticated?
      "<a id=\"exportJson\" class=\"mini-link\" href=\"/api/events/export\" download>Export JSON</a><a id=\"exportCsv\" class=\"mini-link\" href=\"/api/events/export?format=csv\" download>CSV</a>")
    "<span id=\"eventCountLabel\">0 events</span></span></div>"
    "<div id=\"errorBox\" class=\"error hidden\"></div><div class=\"table-wrap\"><table><thead><tr><th>Time</th><th>Level</th><th>Source</th><th>Type</th><th>Message</th><th>Metadata</th></tr></thead><tbody id=\"eventsBody\"><tr><td colspan=\"6\" class=\"empty\">No events yet.</td></tr></tbody></table></div></article>"
      "<aside class=\"panel side\"><h2>Levels</h2><div id=\"levelBreakdown\" class=\"bars\"></div><h2>Top sources</h2><div id=\"topSources\" class=\"list\"></div><h2>Top types</h2><div id=\"topTypes\" class=\"list\"></div></aside>"
      "</section></main>"))))

(def login-errors
  {:invalid "Invalid admin credentials."
   :throttled "Too many failed attempts. Wait a minute and try again."
   :csrf "The login form expired. Please try again."})

(defn login [view-state csrf]
  (layout
   "Clojure EventPulse Admin Login"
   {}
   (str
    "<main class=\"shell login-shell\">"
    "<section class=\"login-panel panel\">"
    "<p class=\"eyebrow\">Admin access</p><h1>Clojure EventPulse</h1>"
    "<p class=\"login-copy\">Sign in to view real event data. Public visitors only see demo data.</p>"
    (when-let [message (get login-errors view-state)]
      (str "<div class=\"error\">" message "</div>"))
    "<form method=\"post\" action=\"/login\" class=\"login-form\">"
    "<input type=\"hidden\" name=\"csrf\" value=\"" csrf "\">"
    "<label>Username<input name=\"username\" autocomplete=\"username\" required></label>"
    "<label>Password<input name=\"password\" type=\"password\" autocomplete=\"current-password\" required></label>"
    "<button type=\"submit\">Login</button>"
    "</form><p><a href=\"/\">Back to dashboard</a></p>"
    "</section></main>")))

(defn docs []
  (layout
   "Clojure EventPulse Docs"
   {:path "/docs" :description "How to send events to Clojure EventPulse: JSON format, authentication, endpoints and allowed levels."}
   (str
    "<main class=\"shell docs\">"
    "<header class=\"topbar\"><div><p class=\"eyebrow\">Documentation</p><h1>Clojure EventPulse</h1></div><nav><a href=\"/\">Dashboard</a><a href=\"/privacy\">Privacy</a><a href=\"/login\">Admin login</a>" theme-button "</nav></header>"
    "<section class=\"panel\"><h2>What it does</h2><p>Clojure EventPulse receives JSON events from VPS projects, validates them, stores recent history in SQLite, and streams updates to the dashboard with Server-Sent Events.</p></section>"
    "<section class=\"panel\"><h2>Event JSON</h2><pre><code>{\n  \"source\": \"weather-sim\",\n  \"level\": \"warning\",\n  \"type\": \"high_cpu\",\n  \"message\": \"Simulation tick delayed\",\n  \"metadata\": {\n    \"cpu\": 91,\n    \"service\": \"simulation\"\n  }\n}</code></pre><p>Required fields: source, level, type, message. Optional field: metadata object.</p></section>"
    "<section class=\"panel\"><h2>Authentication</h2><p>POST requests require the header <code>X-API-Key: &lt;your-api-key&gt;</code>. The real key is stored only in <code>.env</code>.</p>"
    "<pre><code>curl -X POST https://clojure.micutu.com/api/events \\\n  -H 'Content-Type: application/json' \\\n  -H 'X-API-Key: REPLACE_WITH_API_KEY' \\\n  -d '{\"source\":\"weather-sim\",\"level\":\"warning\",\"type\":\"high_cpu\",\"message\":\"Simulation tick delayed\",\"metadata\":{\"cpu\":91}}'</code></pre></section>"
    "<section class=\"panel\"><h2>Endpoints</h2><ul><li>GET /health</li><li>GET /api/events?source=&amp;level=&amp;type=&amp;limit=</li><li>GET /api/events/stats</li><li>GET /api/events/stream</li><li>POST /api/events</li><li>GET /docs</li></ul></section>"
    "<section class=\"panel\"><h2>Allowed levels</h2><p><code>debug</code>, <code>info</code>, <code>warning</code>, <code>error</code>, <code>critical</code></p></section>"
    "</main>")))

(defn privacy [retention-days]
  (layout
   "Clojure EventPulse Privacy"
   {:path "/privacy" :description "What Clojure EventPulse stores, for how long, and what it never collects."}
   (str
    "<main class=\"shell docs\">"
    "<header class=\"topbar\"><div><p class=\"eyebrow\">Privacy</p><h1>Clojure EventPulse</h1></div><nav><a href=\"/\">Dashboard</a><a href=\"/docs\">Docs</a>" theme-button "</nav></header>"
    "<section class=\"panel\"><h2>No tracking, ever</h2><p>This site runs no analytics, no advertising, no fingerprinting, and loads nothing from third parties. Every stylesheet, script, and image is served from this domain. There are no external fonts, CDNs, or beacons.</p></section>"
    "<section class=\"panel\"><h2>Cookies</h2><p>Public visitors receive <strong>zero cookies</strong>. Only the operator's admin login uses two strictly necessary cookies: a random session token and a CSRF token. Both are HttpOnly, Secure, and SameSite. No cookie is ever used for tracking.</p></section>"
    "<section class=\"panel\"><h2>IP addresses</h2><p>The application never stores IP addresses. Ingested events keep only a short keyed-HMAC tag derived from the sender address with a server-side secret, so raw addresses cannot be recovered from stored data. The application performs no per-request access logging.</p></section>"
    "<section class=\"panel\"><h2>Data retention</h2><p>Events are automatically deleted after "
    (str retention-days)
    " days, and at most 5,000 recent events are kept at any time. Unauthenticated visitors are only ever shown synthetic demo data, never real events.</p></section>"
    "<section class=\"panel\"><h2>Transport security</h2><p>All traffic is encrypted with TLS and protected by HSTS. Responses carry a strict Content Security Policy and dynamic pages are marked non-cacheable.</p></section>"
    "<section class=\"panel\"><h2>Contact</h2><p>Security reports are welcome; see <a href=\"/.well-known/security.txt\">security.txt</a>.</p></section>"
    "</main>")))
