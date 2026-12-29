(ns eventpulse.routes-test
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [eventpulse.auth :as auth]
            [eventpulse.db :as db]
            [eventpulse.routes :as routes])
  (:import [java.io ByteArrayInputStream File]))

(def test-password "routes-test-password-1234")

(def config
  {:api-key "routes-test-api-key"
   :admin-username "admin"
   :admin-password-hash (auth/hash-password test-password)
   :hash-secret "routes-test-secret"
   :retention-days 30})

(def handler (routes/app config))

(use-fixtures :once
  (fn [run-tests]
    (let [file (File/createTempFile "eventpulse-test" ".sqlite3")]
      (db/init! (.getAbsolutePath file))
      (try
        (run-tests)
        (finally
          (.delete file))))))

(defn- request
  ([method uri] (request method uri nil))
  ([method uri {:keys [headers body form]}]
   (let [body-string (cond
                       form (str/join "&" (map (fn [[k v]] (str k "=" v)) form))
                       body body
                       :else nil)]
     (cond-> {:request-method method
              :uri uri
              :headers (or headers {})
              :scheme :http
              :remote-addr "127.0.0.1"}
       body-string (assoc :body (ByteArrayInputStream. (.getBytes body-string "UTF-8")))))))

(defn- cookie-of [response]
  (some-> (get-in response [:headers "Set-Cookie"])
          (str/split #";")
          first))

(defn- csrf-of [response]
  (second (re-find #"name=\"csrf\" value=\"([^\"]+)\"" (:body response))))

(defn- login! []
  (let [page (handler (request :get "/login"))
        csrf-cookie (cookie-of page)
        csrf (csrf-of page)
        response (handler (request :post "/login"
                                   {:headers {"cookie" csrf-cookie
                                              "content-type" "application/x-www-form-urlencoded"}
                                    :form {"username" "admin"
                                           "password" test-password
                                           "csrf" csrf}}))]
    {:response response
     :session-cookie (cookie-of response)}))

(deftest security-headers-present
  (let [response (handler (request :get "/"))]
    (is (= 200 (:status response)))
    (doseq [header ["Content-Security-Policy" "X-Content-Type-Options" "X-Frame-Options"
                    "Cross-Origin-Opener-Policy" "Cross-Origin-Resource-Policy"
                    "Strict-Transport-Security"]]
      (is (some? (get-in response [:headers header])) header))
    (is (not (str/includes? (get-in response [:headers "Content-Security-Policy"]) "unsafe-inline")))))

(deftest public-visitors-see-demo-data
  (let [response (handler (request :get "/api/events"))
        parsed (json/parse-string (:body response) true)]
    (is (= 200 (:status response)))
    (is (true? (:demo parsed))))
  (let [response (handler (request :get "/"))]
    (is (str/includes? (:body response) "Public demo mode"))))

(deftest ingestion-requires-api-key
  (let [event (json/generate-string {:source "test" :level "info" :type "t" :message "m"})]
    (testing "missing key is rejected"
      (is (= 401 (:status (handler (request :post "/api/events" {:body event}))))))
    (testing "valid key stores the event with an hmac client tag"
      (let [response (handler (request :post "/api/events"
                                       {:headers {"x-api-key" "routes-test-api-key"
                                                  "content-length" (str (count event))}
                                        :body event}))
            parsed (json/parse-string (:body response) true)]
        (is (= 201 (:status response)))
        (is (str/starts-with? (get-in parsed [:event :client_id]) "hmac:"))))))

(deftest login-flow
  (testing "post without csrf is rejected"
    (let [response (handler (request :post "/login"
                                     {:form {"username" "admin" "password" test-password}}))]
      (is (= 403 (:status response)))))
  (testing "wrong password with valid csrf is rejected"
    (let [page (handler (request :get "/login"))
          response (handler (request :post "/login"
                                     {:headers {"cookie" (cookie-of page)}
                                      :form {"username" "admin"
                                             "password" "wrong-password-123"
                                             "csrf" (csrf-of page)}}))]
      (is (= 401 (:status response)))))
  (testing "correct credentials log in and unlock real data"
    (auth/clear-login-failures! "admin")
    (let [{:keys [response session-cookie]} (login!)]
      (is (= 303 (:status response)))
      (is (seq session-cookie))
      (let [events (handler (request :get "/api/events" {:headers {"cookie" session-cookie}}))
            parsed (json/parse-string (:body events) true)]
        (is (nil? (:demo parsed))))
      (let [dashboard (handler (request :get "/" {:headers {"cookie" session-cookie}}))]
        (is (str/includes? (:body dashboard) "Admin mode"))))))

(deftest export-requires-admin
  (is (= 401 (:status (handler (request :get "/api/events/export")))))
  (auth/clear-login-failures! "admin")
  (let [{:keys [session-cookie]} (login!)
        response (handler (request :get "/api/events/export"
                                   {:headers {"cookie" session-cookie}}))]
    (is (= 200 (:status response)))
    (is (str/includes? (get-in response [:headers "Content-Disposition"]) "attachment"))))

(deftest timeline-has-sixty-minutes
  (let [response (handler (request :get "/api/events/timeline"))
        parsed (json/parse-string (:body response) true)]
    (is (= 200 (:status response)))
    (is (= 60 (count (:minutes parsed))))))

(deftest unknown-route-is-404
  (is (= 404 (:status (handler (request :get "/nope"))))))

(deftest public-pages-describe-themselves
  (doseq [path ["/" "/docs" "/privacy"]]
    (let [body (:body (handler (request :get path)))]
      (is (str/includes? body (str "<link rel=\"canonical\" href=\"https://clojure.micutu.com" path "\">")))
      (is (= 1 (count (re-seq #"<meta name=\"description\"" body))))
      (is (not (str/includes? body "noindex")))))
  (let [body (:body (handler (request :get "/login")))]
    (is (str/includes? body "noindex"))
    (is (not (str/includes? body "canonical")))))
