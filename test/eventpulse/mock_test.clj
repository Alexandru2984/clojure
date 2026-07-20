(ns eventpulse.mock-test
  (:require [clojure.test :refer [deftest is testing]]
            [eventpulse.mock :as mock]
            [eventpulse.validation :as validation]))

(deftest list-events-filters-and-limits
  (testing "returns demo events by default"
    (is (pos? (count (mock/list-events {})))))
  (testing "limit is respected and clamped"
    (is (= 2 (count (mock/list-events {:limit 2}))))
    (is (= 1 (count (mock/list-events {:limit 0})))))
  (testing "filters by level"
    (let [rows (mock/list-events {:level "critical"})]
      (is (seq rows))
      (is (every? #(= "critical" (:level %)) rows))))
  (testing "filters by source"
    (let [rows (mock/list-events {:source "demo-api"})]
      (is (every? #(= "demo-api" (:source %)) rows)))))

(deftest mock-events-look-like-real-events
  (testing "every demo event passes real validation"
    (doseq [event (mock/events)]
      (is (:valid? (validation/validate-event
                    (select-keys event [:source :level :type :message :metadata])))
          (:type event))))
  (testing "levels are all in the allowed set"
    (is (every? validation/allowed-levels (map :level (mock/events))))))

(deftest stats-are-flagged-as-demo
  (let [stats (mock/stats)]
    (is (true? (:demo stats)))
    (is (pos? (:total stats)))
    (is (seq (:by_level stats)))
    (is (<= (count (:top_sources stats)) 8))))

(deftest timeline-has-sixty-buckets
  (let [buckets (mock/timeline)]
    (is (= 60 (count buckets)))
    (is (every? #(and (contains? % :minute) (contains? % :count)) buckets))
    (is (every? #(nat-int? (:count %)) buckets))))
