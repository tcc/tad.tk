(ns tad.web.ops.prom
  (:require [babashka.fs :as fs]
            [babashka.process :as bp]
            [taoensso.timbre :as tmbr]
            [clojure.core.async :as async]
            [clojure.string :as str]
            [org.httpkit.client :as hkc]
            [clojure.java.io :as io]
            #_[integrant.core :as ig]
            #_[hiccup2.core :as html]
            #_[sci.core :as sci]
            [selmer.parser :as sp]
            [cheshire.core :as ches]
            [tad.web.store :refer [st-get st-put! st-put st-delete]]
            [tad.core.proc :as tp]
            [tad.web.logging :as twl]
            [tad.web.config :as twc]
            [tad.web.ops.fossil :as fsl]
            [tad.web.ops.robot :as rbt]
            )
  #_(:import [java.net URLDecoder URLEncoder]
           [java.time Instant Duration ZonedDateTime ZoneId]))


(defonce myproc-prm (atom nil))
(defonce myproc-pgw (atom nil))

(def prm_cfg (twc/get-prom))

(def prm_cmd (atom (str (:prm-bin prm_cfg)
                        " --config.file=" twc/D_PRM_CFG
                        " --web.listen-address=" (:prm-web prm_cfg)
                        " --storage.tsdb.path=" (:tsdb-pth prm_cfg)
                        )))
(def pgw_cmd (atom (str (:pgw-bin prm_cfg)
                        )))

(def tout (tp/writer-chan *out*))

(defn is_running? []
  ;;(tmbr/info ">>>prm proc: " (str @myproc-prm))
  ;;(tmbr/info ">>>pgw proc: " (str @myproc-pgw))
  (if (or (nil? @myproc-prm) (nil? @myproc-pgw))
    false
    (and (bp/alive? @myproc-prm) (bp/alive? @myproc-pgw))))

(defn chid [ch]  (-> ch str (clojure.string/split #"@") last))
(defn proc-chid [p] (map #(chid (get p %)) [:cout :cerr]))

(defn start []
  (let [;;prom
        ch_proc-prm (async/chan 10)
        p-sd-prm (partial tp/p-shutdown-ch ch_proc-prm)
        p-ex-prm (partial tp/p-exit-ch ch_proc-prm)
        _ (println "prm cmd->" prm_cmd)
        proc-prm (tp/proc-chan @prm_cmd {:shutdown p-sd-prm :exit-fn p-ex-prm})
        ;;_ (println "prm proc->" proc-prm)
        pid (tp/get-pool-id @tp/proc-pool)
        os-pid-prm (-> proc-prm :proc .pid)
        _ (println "  prm proc id->" os-pid-prm)
        _ (swap! tp/proc-os assoc os-pid-prm pid)
        val-prm (assoc proc-prm :pid pid :cproc ch_proc-prm)
        _ (swap! tp/proc-pool assoc pid val-prm)
        _ (reset! myproc-prm proc-prm)
        ;;pushgw
        ch_proc-pgw (async/chan 10)
        p-sd-pgw (partial tp/p-shutdown-ch ch_proc-pgw)
        p-ex-pgw (partial tp/p-exit-ch ch_proc-pgw)
        _ (println "pgw cmd->" pgw_cmd)
        proc-pgw (tp/proc-chan @pgw_cmd {:shutdown p-sd-pgw :exit-fn p-ex-pgw})
        ;;_ (println "pgw proc->" proc-pgw)
        pid (tp/get-pool-id @tp/proc-pool)
        os-pid-pgw (-> proc-pgw :proc .pid)
        _ (println "  pgw proc id->" os-pid-pgw)
        _ (swap! tp/proc-os assoc os-pid-pgw pid)
        val-pgw (assoc proc-pgw :pid pid :cproc ch_proc-pgw)
        _ (swap! tp/proc-pool assoc pid val-pgw)
        _ (reset! myproc-pgw proc-pgw)
        c2p (zipmap (into [] cat
                          (map proc-chid [val-prm val-pgw]))
                    [val-prm val-prm val-pgw val-pgw])
        ch_port (async/chan)]
    (async/thread
      (println "prom bgn >>>>>>>>>>>>>>>>")
       (loop []
         (when-let [[v c] (async/alts!! [(:cout val-prm) (:cerr val-prm)
                                         (:cout val-pgw) (:cerr val-pgw)])
                    ;;v (async/<!! (:cout val))
                    ]
           (let [val-x (get c2p (chid c))]
             ;;(println "v::\n" v)
             (async/>!! tout "===[out]===\n")
             ;;(async/>!! tout {:pid (:pid val-x) :out v})
             ;;(async/>!! tout "\n")
             (if (and (find-var 'user/kvs) (-> v nil? not))
               (let [kvs @(resolve 'user/kvs)
                     mm (re-find #".+msg=\"Listening on\".+:(\d+)" (str/trim v))]
                 (if (re-find #"(9090|9091)" v) (println ">>>" v))
                 (when (= (count mm) 2)
                   (println "mm::" mm)
                   (when (clojure.string/includes? (:prm-web prm_cfg) (get mm 1))
                     (println "prm w: " (:prm-web prm_cfg))
                     (st-put! kvs :prm-url (str "http://" (:prm-web prm_cfg)))
                     (st-put! kvs :prm-port (get mm 1)))
                   (when (clojure.string/includes? (:pgw-web prm_cfg) (get mm 1))
                     (println "pgw: " (:pgw-web prm_cfg))
                     (st-put! kvs :pgw-url (str "http://" (:pgw-web prm_cfg)))
                     (st-put! kvs :pgw-port (get mm 1)))
                   (async/>!! ch_port "on port"))
                 ))
             (if-not (or (nil? v) #_(= c (:cerr val))) (recur)))))
       (println "prom end >>>>>>>>>>>>>>>>"))
    (println "waiting 1 ... " (async/<!! ch_port))
    (println "waiting 2 ... " (async/<!! ch_port))
    {:pid-prm (:pid val-prm) :pid-pgw (:pid val-pgw) :res "ok"}
    ))

(defn stop []
  (when (-> @myproc-prm nil? not)
    (bp/destroy @myproc-prm)
    ;;(reset! myproc nil)
    (try (bp/check @myproc-prm)
         (catch Exception e "check ex!"))
    (when (find-var 'user/kvs)
      (st-delete @(resolve 'user/kvs) :prm-web)
      (st-delete @(resolve 'user/kvs) :prm-port)))
  (when (-> @myproc-pgw nil? not)
    (bp/destroy @myproc-pgw)
    ;;(reset! myproc nil)
    (try (bp/check @myproc-pgw)
         (catch Exception e "check ex!"))
    (when (find-var 'user/kvs)
      (st-delete @(resolve 'user/kvs) :pgw-web)
      (st-delete @(resolve 'user/kvs) :pgw-port)))
  (and (-> @myproc-prm nil? not)
       (-> @myproc-pgw nil? not)
       (not (bp/alive? @myproc-prm))
       (not (bp/alive? @myproc-pgw)))
  )

(defonce loop_ch (async/chan))
(defonce loop_thrd (atom nil))
(defonce loop_cond (atom []))

(defn metric-server [svc]
  (let [[ful-name is-run]
        (cond 
          (= svc "fsl") ["fossil" (if (fsl/is_running?) "1" "0")]
          (= svc "rbt") ["robot" (if (rbt/is_running?) "1" "0")]
          :else [nil nil])]
    ;;(println "  " ful-name ":" is-run)
    (when (and ful-name (is_running?))
      ;;(println "  output prom")
      @(hkc/put (str "http://127.0.0.1:9091/metrics/job/tad.tk/instance/" ful-name) {:body (str "# TYPE server_status gauge\nserver_status " is-run "\n")}))
    ))

(defn metric-dispatcher [lst]
  (loop [svcs lst]
    (when-let [svc (first svcs)]
      (metric-server svc)
      (recur (rest svcs)))))

(defn make-loop-thread []
  (when (nil? @loop_thrd)
    (reset!
     loop_thrd
     (async/thread
       (loop []
         (when-let [[v c] (async/alts!! [loop_ch (async/timeout 5000)])]
           ;;(println "loop...")
           (when (and (not= c loop_ch) (> (count @loop_cond) 0)) ;; timeout bgn
             ;;(println "cond:" @loop_cond)
             (metric-dispatcher @loop_cond)
             ) ;; timeout end
           (if (or
                (and (= c loop_ch) (= v :stop))
                (= (count @loop_cond) 0))
             :stop
             (recur))
           ))) ;; thread
     )
    (async/thread
      (println "loop_thrd done->" (async/<!! @loop_thrd))
      (reset! loop_thrd nil))
    ))

(defn prm_monitoring [corr_id params]
  (println "params: " params)
  (let [lst (:lst params)]
    (reset! loop_cond lst)
    (make-loop-thread)
    nil)
  )

(defn prm_mnt-svc [res]
  (let [;;cfg (twc/get-robot)
        ;;_ (println "cfg:" cfg)
        r (is_running?)
        ;;base (:code cfg)
        ]
    (if res (swap! res merge {:running r :mnt-svc @loop_cond}))
    ))
