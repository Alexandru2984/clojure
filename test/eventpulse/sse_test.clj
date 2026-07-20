(ns eventpulse.sse-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [eventpulse.sse :as sse])
  (:import [java.util.concurrent LinkedBlockingQueue]))

(use-fixtures :each
  (fn [run-tests]
    (reset! sse/subscribers {})
    (reset! sse/mock-streams 0)
    (run-tests)))

(deftest broadcast-delivers-to-every-subscriber
  (let [a (LinkedBlockingQueue. 10)
        b (LinkedBlockingQueue. 10)]
    (reset! sse/subscribers {"a" a "b" b})
    (sse/broadcast! {:event "created" :data {:id 1}})
    (is (= {:event "created" :data {:id 1}} (.poll a)))
    (is (= {:event "created" :data {:id 1}} (.poll b)))))

(deftest broadcast-drops-oldest-when-a-queue-is-full
  (let [q (LinkedBlockingQueue. 1)]
    (.offer q {:event "old"})
    (reset! sse/subscribers {"slow" q})
    (sse/broadcast! {:event "new"})
    (testing "the newest event replaces the stale one instead of blocking"
      (is (= {:event "new"} (.poll q)))
      (is (nil? (.poll q))))
    (is (contains? @sse/subscribers "slow") "subscriber that accepted the retry stays")))

(deftest real-stream-registers-and-caps
  (testing "a fresh stream registers a subscriber and returns event-stream"
    (let [response (sse/stream-response)]
      (is (= 200 (:status response)))
      (is (= "text/event-stream; charset=utf-8" (get-in response [:headers "Content-Type"])))
      (is (= 1 (count @sse/subscribers)))))
  (testing "at capacity a new stream is refused with 503"
    (reset! sse/subscribers
            (into {} (map (fn [i] [(str i) (LinkedBlockingQueue. 1)]) (range sse/max-subscribers))))
    (let [response (sse/stream-response)]
      (is (= 503 (:status response)))
      (is (= sse/max-subscribers (count @sse/subscribers)) "no subscriber added past the cap"))))

(deftest mock-stream-caps-concurrency
  (testing "under the cap a mock stream is served"
    (reset! sse/mock-streams (dec sse/max-mock-streams))
    (is (= 200 (:status (sse/mock-stream-response)))))
  (testing "at the cap the mock stream is refused"
    (reset! sse/mock-streams sse/max-mock-streams)
    (is (= 503 (:status (sse/mock-stream-response))))))
