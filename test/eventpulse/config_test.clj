(ns eventpulse.config-test
  (:require [clojure.test :refer [deftest is testing]]
            [eventpulse.config :as config])
  (:import [java.io File]))

(defn- write-env! [contents]
  (let [file (File/createTempFile "eventpulse-env" ".env")]
    (spit file contents)
    (.deleteOnExit file)
    (.getAbsolutePath file)))

(deftest parses-values-and-types
  (let [path (write-env! (str "APP_HOST=0.0.0.0\n"
                              "APP_PORT=9001\n"
                              "APP_API_KEY=secret-key\n"
                              "ADMIN_USERNAME=root\n"
                              "ADMIN_PASSWORD_HASH=pbkdf2_sha256$1$a$b\n"
                              "APP_HASH_SECRET=fixed-secret\n"
                              "EVENT_RETENTION_DAYS=7\n"
                              "DB_PATH=/tmp/x.sqlite3\n"))
        cfg (config/load-config path)]
    (is (= "0.0.0.0" (:host cfg)))
    (is (= 9001 (:port cfg)))
    (is (= "secret-key" (:api-key cfg)))
    (is (= "root" (:admin-username cfg)))
    (is (= "fixed-secret" (:hash-secret cfg)))
    (is (= 7 (:retention-days cfg)))
    (is (= "/tmp/x.sqlite3" (:db-path cfg)))))

(deftest applies-defaults-for-missing-keys
  (let [cfg (config/load-config (write-env! "APP_API_KEY=only-key\n"))]
    (is (= "127.0.0.1" (:host cfg)) "binds to loopback by default")
    (is (= 8120 (:port cfg)))
    (is (= "admin" (:admin-username cfg)))
    (is (= 30 (:retention-days cfg)))
    (is (= "data/eventpulse.sqlite3" (:db-path cfg)))))

(deftest hash-secret-falls-back-to-random
  (testing "without APP_HASH_SECRET each load gets its own random, non-empty secret"
    (let [path (write-env! "APP_API_KEY=k\n")
          a (:hash-secret (config/load-config path))
          b (:hash-secret (config/load-config path))]
      (is (seq a))
      (is (seq b))
      (is (not= a b)))))

(deftest tolerates-comments-blanks-and-bad-port
  (let [cfg (config/load-config (write-env! (str "# a comment\n"
                                                 "\n"
                                                 "APP_API_KEY=k\n"
                                                 "APP_PORT=not-a-number\n")))]
    (is (= "k" (:api-key cfg)))
    (is (= 8120 (:port cfg)) "invalid port falls back to the default")))

(deftest missing-file-yields-defaults
  (let [cfg (config/load-config "/nonexistent/path/.env")]
    (is (= "127.0.0.1" (:host cfg)))
    (is (= "" (:api-key cfg)))))
