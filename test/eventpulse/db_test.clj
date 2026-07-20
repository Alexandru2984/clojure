(ns eventpulse.db-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [eventpulse.db :as db]
            [next.jdbc :as jdbc])
  (:import [java.io File]
           [java.time Instant]))

(use-fixtures :each
  (fn [run-tests]
    (let [file (File/createTempFile "eventpulse-db-test" ".sqlite3")]
      (db/init! (.getAbsolutePath file))
      (jdbc/execute! @db/datasource ["DELETE FROM events"])
      (try
        (run-tests)
        (finally
          (.delete file))))))

(defn- sample [overrides]
  (merge {:source "svc" :level "info" :type "ping" :message "hello" :metadata {} :client-id "hmac:abc"}
         overrides))

(deftest insert-returns-stored-row-with-parsed-metadata
  (let [stored (db/insert-event! (sample {:metadata {:cpu 91}}))]
    (is (pos? (:id stored)))
    (is (= "svc" (:source stored)))
    (is (= {:cpu 91} (:metadata stored)))
    (is (some? (:received_at stored)))))

(deftest list-events-filters-and-orders
  (db/insert-event! (sample {:source "api" :level "error" :type "timeout" :message "a"}))
  (db/insert-event! (sample {:source "web" :level "info" :type "hit" :message "b"}))
  (db/insert-event! (sample {:source "api" :level "info" :type "hit" :message "c"}))
  (testing "newest first"
    (is (= ["c" "b" "a"] (mapv :message (db/list-events {})))))
  (testing "filter by source"
    (is (= #{"api"} (set (map :source (db/list-events {:source "api"}))))))
  (testing "filter by level"
    (is (= #{"error"} (set (map :level (db/list-events {:level "error"}))))))
  (testing "filter by type combines with others"
    (is (= ["c"] (mapv :message (db/list-events {:source "api" :type "hit"})))))
  (testing "limit is clamped to at least 1"
    (is (= 1 (count (db/list-events {:limit 0}))))
    (is (= 1 (count (db/list-events {:limit -5}))))))

(deftest stats-aggregates-events
  (db/insert-event! (sample {:level "error" :source "api"}))
  (db/insert-event! (sample {:level "error" :source "api"}))
  (db/insert-event! (sample {:level "warning" :source "web"}))
  (let [stats (db/stats)]
    (is (= 3 (:total stats)))
    (is (= 3 (:last_60_minutes stats)))
    (is (= 2 (:count (first (:by_level stats)))) "most frequent level first")
    (is (= "api" (:name (first (:top_sources stats)))))
    (is (some? (:last_event_at stats)))))

(deftest timeline-returns-sixty-minute-buckets
  (db/insert-event! (sample {}))
  (let [buckets (db/timeline)]
    (is (= 60 (count buckets)))
    (is (every? #(contains? % :minute) buckets))
    (is (every? #(contains? % :count) buckets))
    (is (= 1 (reduce + (map :count buckets))) "the single fresh event lands in one bucket")))

(deftest purge-expired-removes-only-old-rows
  (let [fresh (db/insert-event! (sample {:message "fresh"}))
        old-time (str (.minusSeconds (Instant/now) (* 40 86400)))]
    (jdbc/execute! @db/datasource
                   ["INSERT INTO events (source, level, type, message, metadata, received_at, client_id)
                     VALUES ('svc','info','ping','old','{}',?,'hmac:abc')" old-time])
    (is (= 2 (count (db/list-events {}))))
    (db/purge-expired! 30)
    (let [remaining (db/list-events {})]
      (is (= 1 (count remaining)))
      (is (= "fresh" (:message (first remaining))))
      (is (= (:id fresh) (:id (first remaining)))))
    (testing "zero or nil retention is a no-op"
      (db/purge-expired! 0)
      (db/purge-expired! nil)
      (is (= 1 (count (db/list-events {})))))))
