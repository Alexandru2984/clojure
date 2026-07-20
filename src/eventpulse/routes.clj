(ns eventpulse.routes
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [eventpulse.auth :as auth]
            [eventpulse.db :as db]
            [eventpulse.mock :as mock]
            [eventpulse.sse :as sse]
            [eventpulse.validation :as validation]
            [eventpulse.views :as views]
            [ring.util.codec :as codec]
            [ring.util.response :as response])
  (:import [java.io ByteArrayOutputStream]))

(def security-headers
  {"X-Content-Type-Options" "nosniff"
   "X-Frame-Options" "DENY"
   "Referrer-Policy" "strict-origin-when-cross-origin"
   "Permissions-Policy" "geolocation=(), microphone=(), camera=()"
   "Content-Security-Policy" "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"
   "Cross-Origin-Opener-Policy" "same-origin"
   "Cross-Origin-Resource-Policy" "same-origin"
   "X-Permitted-Cross-Domain-Policies" "none"
   "Strict-Transport-Security" "max-age=31536000; includeSubDomains"})

(def no-store-headers
  {"Cache-Control" "no-store, no-cache, must-revalidate, private"
   "Pragma" "no-cache"
   "Expires" "0"})

(defn- json-response
  ([body] (json-response 200 body))
  ([status body]
   {:status status
    :headers (merge security-headers no-store-headers {"Content-Type" "application/json; charset=utf-8"})
    :body (json/generate-string body)}))

(defn- html-response [body]
  {:status 200
   :headers (merge security-headers no-store-headers {"Content-Type" "text/html; charset=utf-8"})
   :body body})

(defn- not-found []
  (json-response 404 {:error "Not found"}))

(defn- redirect-response [location]
  {:status 303
   :headers (merge security-headers {"Location" location})
   :body ""})

(defn- query-params [request]
  (codec/form-decode (or (:query-string request) "") "UTF-8"))

(defn- parse-limit [value]
  (when (seq value)
    (try
      (Integer/parseInt value)
      (catch Exception _ nil))))

(defn- read-limited-body [request]
  (let [content-length (some-> (get-in request [:headers "content-length"]) Long/parseLong)]
    (when (and content-length (> content-length validation/max-body-bytes))
      (throw (ex-info "Request body too large" {:status 413})))
    (let [body (:body request)
          buffer (byte-array 4096)
          out (ByteArrayOutputStream.)]
      (loop [total 0]
        (let [n (.read body buffer)]
          (when (pos? n)
            (let [new-total (+ total n)]
              (when (> new-total validation/max-body-bytes)
                (throw (ex-info "Request body too large" {:status 413})))
              (.write out buffer 0 n)
              (recur new-total)))))
      (.toString out "UTF-8"))))

(defn- parse-json-body [request]
  (try
    (json/parse-string (read-limited-body request) true)
    (catch clojure.lang.ExceptionInfo e
      (throw e))
    (catch Exception _
      (throw (ex-info "Malformed JSON body" {:status 400})))))

(defn- parse-form-body [request]
  (codec/form-decode (read-limited-body request) "UTF-8"))

(defn- safe-url-decode [value]
  (try
    (codec/url-decode value)
    (catch Exception _ nil)))

(defn- parse-cookies [request]
  (->> (str/split (or (get-in request [:headers "cookie"]) "") #";")
       (keep (fn [part]
               (let [[k v] (str/split (str/trim part) #"=" 2)
                     k (some-> k safe-url-decode)
                     v (some-> v safe-url-decode)]
                 (when (and (seq k) v)
                   [k v]))))
       (into {})))

(def session-cookie-name "eventpulse_admin")
(def csrf-cookie-name "eventpulse_csrf")

(defn- cookie-value [request base-name]
  (let [cookies (parse-cookies request)]
    (or (get cookies (str "__Host-" base-name))
        (get cookies base-name))))

(defn- secure-request? [request]
  (or (= "https" (get-in request [:headers "x-forwarded-proto"]))
      (= :https (:scheme request))))

(defn- cookie [base-name value max-age secure?]
  (str (if secure? (str "__Host-" base-name) base-name)
       "=" (codec/url-encode value)
       "; Path=/"
       (when max-age (str "; Max-Age=" max-age))
       "; HttpOnly"
       (when secure? "; Secure")
       "; SameSite=Lax"))

(defn- admin-session [request config]
  (let [token (cookie-value request session-cookie-name)]
    (when (seq token)
      (some-> (auth/session token (:admin-username config))
              (assoc :token token)))))

(defn- login-response [request config]
  (-> (redirect-response "/")
      (assoc-in [:headers "Set-Cookie"]
                (cookie session-cookie-name
                        (auth/create-session! (:admin-username config))
                        28800
                        (secure-request? request)))))

(defn- login-page-response [request status view-state]
  (let [csrf (auth/random-token)]
    (-> (html-response (views/login view-state csrf))
        (assoc :status status)
        (assoc-in [:headers "Set-Cookie"]
                  (cookie csrf-cookie-name csrf nil (secure-request? request))))))

(defn- client-id [request config]
  (let [forwarded (first (str/split (or (get-in request [:headers "x-forwarded-for"]) "") #","))
        remote (or (not-empty (str/trim forwarded)) (:remote-addr request) "unknown")]
    (str "hmac:" (subs (auth/hex (auth/hmac-sha256 (:hash-secret config) remote)) 0 16))))

(defn- authorized? [request config]
  (let [expected (:api-key config)
        provided (get-in request [:headers "x-api-key"])]
    (and (seq expected) (auth/constant= expected provided))))

(defn- handle-post-event [request config]
  (if-not (authorized? request config)
    (json-response 401 {:error "Unauthorized"})
    (try
      (let [payload (parse-json-body request)
            result (validation/validate-event payload)]
        (if-not (:valid? result)
          (json-response 400 {:error "Invalid event" :details (:errors result)})
          (let [stored (db/insert-event! (assoc (:event result) :client-id (client-id request config)))]
            (sse/broadcast! {:event "created" :data stored})
            (json-response 201 {:ok true :event stored}))))
      (catch clojure.lang.ExceptionInfo e
        (json-response (or (:status (ex-data e)) 400) {:error (.getMessage e)}))
      (catch Exception e
        (.println System/err (str "POST /api/events failed: " (.getMessage e)))
        (json-response 500 {:error "Internal server error"})))))

(defn- handle-list-events [request]
  (let [params (query-params request)
        level (get params "level")]
    (cond
      (and (seq level) (not (contains? validation/allowed-levels level)))
      (json-response 400 {:error "Invalid level filter"})

      :else
      (json-response {:events (db/list-events {:source (get params "source")
                                               :level level
                                               :type (get params "type")
                                               :limit (parse-limit (get params "limit"))})}))))

(defn- handle-mock-list-events [request]
  (let [params (query-params request)
        level (get params "level")]
    (cond
      (and (seq level) (not (contains? validation/allowed-levels level)))
      (json-response 400 {:error "Invalid level filter"})

      :else
      (json-response {:demo true
                      :events (mock/list-events {:source (get params "source")
                                                 :level level
                                                 :type (get params "type")
                                                 :limit (parse-limit (get params "limit"))})}))))

(defn- handle-login [request config]
  (let [params (parse-form-body request)
        username (get params "username")
        password (get params "password")
        form-csrf (get params "csrf")
        cookie-csrf (cookie-value request csrf-cookie-name)
        throttle-key (str/lower-case (str username))]
    (cond
      (not (and (seq cookie-csrf) (seq form-csrf) (auth/constant= cookie-csrf form-csrf)))
      (login-page-response request 403 :csrf)

      (auth/login-locked? throttle-key)
      (login-page-response request 429 :throttled)

      (and (auth/constant= (:admin-username config) username)
           (auth/verify-password-hash? password (:admin-password-hash config)))
      (do (auth/clear-login-failures! throttle-key)
          (login-response request config))

      :else
      (do (auth/record-login-failure! throttle-key)
          (login-page-response request 401 :invalid)))))

(defn- handle-logout [request config]
  (let [session (admin-session request config)
        form-csrf (get (parse-form-body request) "csrf")]
    (if (and session (auth/constant= (:csrf session) form-csrf))
      (do (auth/destroy-session! (:token session))
          (-> (redirect-response "/")
              (assoc-in [:headers "Set-Cookie"]
                        (cookie session-cookie-name "expired" 0 (secure-request? request)))))
      (redirect-response "/"))))

(def export-columns [:id :received_at :level :source :type :message :metadata :client_id])

(defn- csv-cell [value]
  (let [text (str value)
        text (if (re-find #"^[=+\-@]" text) (str "'" text) text)]
    (str "\"" (str/replace text "\"" "\"\"") "\"")))

(defn- events->csv [events]
  (str (str/join "," (map name export-columns)) "\r\n"
       (apply str
              (for [event events]
                (str (str/join "," (map (fn [column]
                                          (let [value (get event column)]
                                            (csv-cell (if (map? value)
                                                        (json/generate-string value)
                                                        value))))
                                        export-columns))
                     "\r\n")))))

(defn- handle-export [request]
  (let [params (query-params request)
        level (get params "level")]
    (if (and (seq level) (not (contains? validation/allowed-levels level)))
      (json-response 400 {:error "Invalid level filter"})
      (let [events (db/list-events {:source (get params "source")
                                    :level level
                                    :type (get params "type")
                                    :limit (parse-limit (get params "limit"))})]
        (if (= "csv" (get params "format"))
          {:status 200
           :headers (merge security-headers no-store-headers
                           {"Content-Type" "text/csv; charset=utf-8"
                            "Content-Disposition" "attachment; filename=\"eventpulse-events.csv\""})
           :body (events->csv events)}
          {:status 200
           :headers (merge security-headers no-store-headers
                           {"Content-Type" "application/json; charset=utf-8"
                            "Content-Disposition" "attachment; filename=\"eventpulse-events.json\""})
           :body (json/generate-string {:events events})})))))

(defn- static-response [uri]
  (when-let [content-type (case uri
                            "/styles.css" "text/css; charset=utf-8"
                            "/app.js" "application/javascript; charset=utf-8"
                            "/theme.js" "application/javascript; charset=utf-8"
                            "/favicon.svg" "image/svg+xml"
                            nil)]
    (some-> (response/resource-response (subs uri 1) {:root "public"})
            (update :headers merge security-headers {"Content-Type" content-type
                                                     "Cache-Control" "public, max-age=300"}))))

(def robots-txt
  "User-agent: *\nDisallow: /login\nDisallow: /api/\n")

(def security-txt
  (str "Contact: mailto:984.alexmihai@gmail.com\n"
       "Expires: 2027-07-20T00:00:00.000Z\n"
       "Preferred-Languages: ro, en\n"
       "Canonical: https://clojure.micutu.com/.well-known/security.txt\n"))

(defn- text-response [body]
  {:status 200
   :headers (merge security-headers {"Content-Type" "text/plain; charset=utf-8"
                                     "Cache-Control" "public, max-age=3600"})
   :body body})

(defn app [config]
  (fn [request]
    (try
      (let [method (:request-method request)
            method (if (= method :head) :get method)
            uri (:uri request)
            session (admin-session request config)
            admin? (some? session)]
        (or (static-response uri)
            (case [method uri]
              [:get "/"] (html-response (views/dashboard (:csrf session)))
              [:get "/login"] (login-page-response request 200 nil)
              [:post "/login"] (handle-login request config)
              [:get "/logout"] (redirect-response "/")
              [:post "/logout"] (handle-logout request config)
              [:get "/docs"] (html-response (views/docs))
              [:get "/privacy"] (html-response (views/privacy (:retention-days config)))
              [:get "/robots.txt"] (text-response robots-txt)
              [:get "/.well-known/security.txt"] (text-response security-txt)
              [:get "/health"] (json-response {:status "ok" :service "clojure-eventpulse"})
              [:get "/api/events"] (if admin? (handle-list-events request) (handle-mock-list-events request))
              [:get "/api/events/stats"] (json-response (if admin? (db/stats) (mock/stats)))
              [:get "/api/events/timeline"] (json-response (if admin?
                                                             {:minutes (db/timeline)}
                                                             {:demo true :minutes (mock/timeline)}))
              [:get "/api/events/export"] (if admin?
                                            (handle-export request)
                                            (json-response 401 {:error "Unauthorized"}))
              [:get "/api/events/stream"] (update (if admin?
                                                    (sse/stream-response)
                                                    (sse/mock-stream-response))
                                                  :headers merge security-headers)
              [:post "/api/events"] (handle-post-event request config)
              (not-found))))
      (catch Exception e
        (.println System/err (str "Request failed: " (.getMessage e)))
        (json-response 500 {:error "Internal server error"})))))
