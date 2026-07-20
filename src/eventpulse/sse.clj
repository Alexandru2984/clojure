(ns eventpulse.sse
  (:require [cheshire.core :as json]
            [ring.core.protocols :as protocols])
  (:import [java.io IOException OutputStream]
           [java.util UUID]
           [java.util.concurrent LinkedBlockingQueue TimeUnit]))

(defonce subscribers (atom {}))
(def max-subscribers 64)
(defonce mock-streams (atom 0))
(def max-mock-streams 32)

(def ^:private busy-response
  {:status 503
   :headers {"Content-Type" "application/json; charset=utf-8"
             "Cache-Control" "no-store"}
   :body "{\"error\":\"Too many live streams\"}"})

(defn- sse-bytes [event]
  (.getBytes (str "data: " (json/generate-string event) "\n\n") "UTF-8"))

(defn- ping-bytes []
  (.getBytes ": ping\n\n" "UTF-8"))

(defn broadcast! [event]
  (doseq [[id queue] @subscribers]
    (when-not (.offer queue event)
      (.poll queue)
      (when-not (.offer queue event)
        (swap! subscribers dissoc id)))))

(defn- write-stream! [id queue ^OutputStream out]
  (try
    (loop []
      (let [event (.poll queue 25 TimeUnit/SECONDS)]
        (if event
          (.write out (sse-bytes event))
          (.write out (ping-bytes)))
        (.flush out)
        (recur)))
    (catch IOException _ nil)
    (catch Exception e
      (.println System/err (str "SSE stream error: " (.getMessage e))))
    (finally
      (swap! subscribers dissoc id))))

(def ^:private stream-headers
  {"Content-Type" "text/event-stream; charset=utf-8"
   "Cache-Control" "no-store, no-cache, no-transform"
   "Connection" "keep-alive"
   "X-Accel-Buffering" "no"})

(defn stream-response []
  (let [id (str (UUID/randomUUID))
        queue (LinkedBlockingQueue. 100)
        [_ added] (swap-vals! subscribers
                              #(if (< (count %) max-subscribers)
                                 (assoc % id queue)
                                 %))]
    (if-not (contains? added id)
      busy-response
      (do
        (.offer queue {:event "connected"})
        {:status 200
         :headers stream-headers
         :body (reify protocols/StreamableResponseBody
                 (write-body-to-stream [_ _ output-stream]
                   (write-stream! id queue output-stream)))}))))

(defn mock-stream-response []
  (let [[before _] (swap-vals! mock-streams #(if (< % max-mock-streams) (inc %) %))]
    (if (>= before max-mock-streams)
      busy-response
      {:status 200
       :headers stream-headers
       :body (reify protocols/StreamableResponseBody
               (write-body-to-stream [_ _ output-stream]
                 (try
                   (.write output-stream (sse-bytes {:event "connected" :demo true}))
                   (.flush output-stream)
                   (loop []
                     (Thread/sleep 30000)
                     (.write output-stream (sse-bytes {:event "demo-refresh" :demo true}))
                     (.flush output-stream)
                     (recur))
                   (catch IOException _ nil)
                   (catch InterruptedException _ nil)
                   (catch Exception e
                     (.println System/err (str "Mock SSE stream error: " (.getMessage e))))
                   (finally
                     (swap! mock-streams #(max 0 (dec %)))))))})))
