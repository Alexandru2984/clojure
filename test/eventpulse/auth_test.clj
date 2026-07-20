(ns eventpulse.auth-test
  (:require [clojure.test :refer [deftest is testing]]
            [eventpulse.auth :as auth]))

(deftest password-hashing
  (testing "hash and verify roundtrip"
    (let [hash (auth/hash-password "correct horse battery staple")]
      (is (auth/verify-password-hash? "correct horse battery staple" hash))
      (is (false? (auth/verify-password-hash? "wrong password" hash)))))
  (testing "malformed hashes never verify"
    (is (false? (auth/verify-password-hash? "anything" "")))
    (is (false? (auth/verify-password-hash? "anything" nil)))
    (is (false? (auth/verify-password-hash? "anything" "md5$1$x$y")))))

(deftest constant-compare
  (is (auth/constant= "abc" "abc"))
  (is (false? (auth/constant= "abc" "abd")))
  (is (false? (auth/constant= nil "abc")))
  (is (auth/constant= nil nil)))

(deftest hmac-hex
  (testing "same secret and value produce a stable tag"
    (is (= (auth/hex (auth/hmac-sha256 "secret" "10.0.0.1"))
           (auth/hex (auth/hmac-sha256 "secret" "10.0.0.1")))))
  (testing "different secrets produce different tags"
    (is (not= (auth/hex (auth/hmac-sha256 "secret-a" "10.0.0.1"))
              (auth/hex (auth/hmac-sha256 "secret-b" "10.0.0.1"))))))

(deftest sessions
  (let [token (auth/create-session! "admin")]
    (testing "session is valid for its user and carries a csrf token"
      (is (auth/valid-session? token "admin"))
      (is (seq (:csrf (auth/session token "admin")))))
    (testing "session does not validate for another user"
      (is (false? (auth/valid-session? token "other"))))
    (testing "destroyed session no longer validates"
      (auth/destroy-session! token)
      (is (false? (auth/valid-session? token "admin"))))))

(deftest login-throttling
  (let [key "throttle-test-user"]
    (auth/clear-login-failures! key)
    (testing "not locked before the failure threshold"
      (dotimes [_ (dec auth/max-login-failures)]
        (auth/record-login-failure! key))
      (is (false? (auth/login-locked? key))))
    (testing "locked at the threshold"
      (auth/record-login-failure! key)
      (is (auth/login-locked? key)))
    (testing "clearing failures unlocks"
      (auth/clear-login-failures! key)
      (is (false? (auth/login-locked? key))))))
