(ns eventpulse.auth
  (:require [clojure.string :as str])
  (:import [java.security MessageDigest SecureRandom]
           [java.util Base64]
           [javax.crypto Mac SecretKeyFactory]
           [javax.crypto.spec PBEKeySpec SecretKeySpec]))

(def password-iterations 210000)
(def password-key-bits 256)
(def session-ttl-ms (* 8 60 60 1000))
(def max-sessions 16)
(def max-login-failures 5)
(def max-lockout-ms 60000)
(def max-tracked-usernames 256)
(defonce sessions (atom {}))
(defonce login-failures (atom {}))
(defonce random (SecureRandom.))

(defn now-ms []
  (System/currentTimeMillis))

(defn constant= [a b]
  (let [left (.getBytes (or a "") "UTF-8")
        right (.getBytes (or b "") "UTF-8")]
    (MessageDigest/isEqual left right)))

(defn random-bytes [n]
  (let [bytes (byte-array n)]
    (.nextBytes random bytes)
    bytes))

(defn b64-encode [bytes]
  (.encodeToString (Base64/getUrlEncoder) bytes))

(defn b64-decode [value]
  (.decode (Base64/getUrlDecoder) value))

(defn random-token []
  (b64-encode (random-bytes 32)))

(defn hex [bytes]
  (apply str (map #(format "%02x" (bit-and % 0xff)) bytes)))

(defn hmac-sha256 [secret value]
  (let [mac (Mac/getInstance "HmacSHA256")]
    (.init mac (SecretKeySpec. (.getBytes (str secret) "UTF-8") "HmacSHA256"))
    (.doFinal mac (.getBytes (str (or value "")) "UTF-8"))))

(defn pbkdf2 [password salt iterations key-bits]
  (let [factory (SecretKeyFactory/getInstance "PBKDF2WithHmacSHA256")
        spec (PBEKeySpec. (char-array (or password "")) salt iterations key-bits)]
    (try
      (.getEncoded (.generateSecret factory spec))
      (finally
        (.clearPassword spec)))))

(defn hash-password [password]
  (let [salt (random-bytes 16)
        hash (pbkdf2 password salt password-iterations password-key-bits)]
    (str "pbkdf2_sha256$" password-iterations "$" (b64-encode salt) "$" (b64-encode hash))))

(defn verify-password-hash? [password encoded]
  (try
    (let [[scheme iterations salt hash] (str/split (or encoded "") #"\$")]
      (and (= scheme "pbkdf2_sha256")
           (seq iterations)
           (seq salt)
           (seq hash)
           (let [iterations (Integer/parseInt iterations)
                 expected (b64-decode hash)
                 actual (pbkdf2 password (b64-decode salt) iterations (* 8 (alength expected)))]
             (MessageDigest/isEqual expected actual))))
    (catch Exception _ false)))

(defn cleanup-sessions! []
  (let [cutoff (now-ms)]
    (swap! sessions
           (fn [current]
             (->> current
                  (filter (fn [[_ session]] (> (:expires-at session) cutoff)))
                  (sort-by (comp :created-at second) >)
                  (take max-sessions)
                  (into {}))))))

(defn create-session! [username]
  (cleanup-sessions!)
  (let [token (random-token)
        now (now-ms)]
    (swap! sessions assoc token {:username username
                                 :csrf (random-token)
                                 :created-at now
                                 :expires-at (+ now session-ttl-ms)})
    token))

(defn session [token username]
  (cleanup-sessions!)
  (when-let [session (get @sessions token)]
    (when (and (constant= username (:username session))
               (> (:expires-at session) (now-ms)))
      session)))

(defn valid-session? [token username]
  (boolean (session token username)))

(defn destroy-session! [token]
  (swap! sessions dissoc token))

(defn- lockout-ms [failures]
  (let [over (max 0 (- failures max-login-failures))]
    (min max-lockout-ms (* 5000 (bit-shift-left 1 (min 4 over))))))

(defn login-locked? [key]
  (boolean
   (when-let [{:keys [locked-until]} (get @login-failures key)]
     (> locked-until (now-ms)))))

(defn record-login-failure! [key]
  (swap! login-failures
         (fn [failures]
           (let [failures (if (>= (count failures) max-tracked-usernames)
                            (->> failures
                                 (sort-by (comp :updated-at second) >)
                                 (take (quot max-tracked-usernames 2))
                                 (into {}))
                            failures)
                 attempt (inc (:failures (get failures key) 0))
                 now (now-ms)]
             (assoc failures key {:failures attempt
                                  :updated-at now
                                  :locked-until (if (>= attempt max-login-failures)
                                                  (+ now (lockout-ms attempt))
                                                  0)})))))

(defn clear-login-failures! [key]
  (swap! login-failures dissoc key))

(defn -main [& _args]
  (let [password (str/trim (slurp *in*))]
    (when (str/blank? password)
      (throw (ex-info "Password must be provided on stdin" {})))
    (println (hash-password password))))
