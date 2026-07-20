(ns eventpulse.validation-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [eventpulse.validation :as validation]))

(def base-event
  {:source "weather-sim"
   :level "warning"
   :type "high_cpu"
   :message "Simulation tick delayed"})

(deftest accepts-valid-events
  (testing "minimal valid event"
    (is (:valid? (validation/validate-event base-event))))
  (testing "valid event with metadata"
    (is (:valid? (validation/validate-event (assoc base-event :metadata {:cpu 91})))))
  (testing "every allowed level is accepted"
    (doseq [level validation/allowed-levels]
      (is (:valid? (validation/validate-event (assoc base-event :level level))) level))))

(deftest rejects-structural-problems
  (testing "non-map payload"
    (is (false? (:valid? (validation/validate-event "not a map"))))
    (is (false? (:valid? (validation/validate-event [1 2 3])))))
  (testing "missing required field"
    (is (false? (:valid? (validation/validate-event (dissoc base-event :message))))))
  (testing "unknown field"
    (is (false? (:valid? (validation/validate-event (assoc base-event :extra true)))))))

(deftest rejects-field-content-problems
  (testing "invalid level"
    (is (false? (:valid? (validation/validate-event (assoc base-event :level "warn"))))))
  (testing "blank strings"
    (doseq [field [:source :type :message]]
      (is (false? (:valid? (validation/validate-event (assoc base-event field "   ")))) field)))
  (testing "non-string required fields"
    (doseq [field [:source :type :message]]
      (is (false? (:valid? (validation/validate-event (assoc base-event field 42)))) field)))
  (testing "metadata must be an object when present"
    (is (false? (:valid? (validation/validate-event (assoc base-event :metadata "nope")))))
    (is (false? (:valid? (validation/validate-event (assoc base-event :metadata [1 2])))))))

(deftest enforces-length-and-size-limits
  (testing "source over the max length"
    (is (false? (:valid? (validation/validate-event
                          (assoc base-event :source (apply str (repeat (inc validation/max-source-length) "a"))))))))
  (testing "type over the max length"
    (is (false? (:valid? (validation/validate-event
                          (assoc base-event :type (apply str (repeat (inc validation/max-type-length) "a"))))))))
  (testing "message over the max length"
    (is (false? (:valid? (validation/validate-event
                          (assoc base-event :message (apply str (repeat (inc validation/max-message-length) "a"))))))))
  (testing "metadata over the byte budget"
    (let [big (into {} (map (fn [i] [(keyword (str "k" i)) "xxxxxxxxxx"]) (range 1000)))]
      (is (false? (:valid? (validation/validate-event (assoc base-event :metadata big))))))))

(deftest normalizes-accepted-events
  (testing "string fields are trimmed and metadata defaults to an empty map"
    (let [result (validation/validate-event (assoc base-event
                                                   :source "  weather-sim  "
                                                   :message "  spaced  "))]
      (is (:valid? result))
      (is (= "weather-sim" (get-in result [:event :source])))
      (is (= "spaced" (get-in result [:event :message])))
      (is (= {} (get-in result [:event :metadata])))
      (is (not (str/blank? (get-in result [:event :type])))))))
