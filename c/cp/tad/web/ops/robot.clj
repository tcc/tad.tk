(ns tad.web.ops.robot
  (:require [babashka.fs :as fs]
            [babashka.process :as bp]
            [taoensso.timbre :as tmbr]
            [clojure.core.async :as async]
            [clojure.string :as str]
            [clojure.java.io :as io]
            #_[integrant.core :as ig]
            #_[hiccup2.core :as html]
            #_[sci.core :as sci]
            [selmer.parser :as sp]
            #_[cheshire.core :as ches]
            [tad.web.store :refer [st-get st-put! st-put st-delete]]
            [tad.core.proc :as tp]
            [tad.web.logging :as twl]
            [tad.web.config :as twc]
            )
  (:import #_[java.net URLDecoder URLEncoder]
           [java.time Instant Duration ZonedDateTime ZoneId]))

(defonce myproc (atom nil))

(def rbt_cfg (get-in (twc/get-config) [:robot]))

(def jav_cmd
  (if-let [r (get-in rbt_cfg [:cmd])] r "java"))
(def rbt_base
  (if-let [r (get-in rbt_cfg [:code])] r "var/robot"))
(def svr_cmd (atom (str jav_cmd
                        " --enable-native-access=ALL-UNNAMED"
                        " -cp "(:sikulix-jar rbt_cfg)
                        " org.sikuli.script.support.SikulixAPI"
                        " -p")))

(def tout (tp/writer-chan *out*))

(defn is_running? []
  ;;(tmbr/info ">>>rbt proc: " (str @myproc))
  (if (nil? @myproc)
    false
    (bp/alive? @myproc)))

(defn start []
  (let [cproc (async/chan 10)
        p-sd (partial tp/p-shutdown-ch cproc)
        p-ex (partial tp/p-exit-ch cproc)
        req @svr_cmd
        ;;_ (println "req->" req)
        proc (tp/proc-chan req {:shutdown p-sd :exit-fn p-ex})
        ;;_ (println "proc->" proc)
        pid (tp/get-pool-id @tp/proc-pool)
        os-pid (-> proc :proc .pid)
        _ (swap! tp/proc-os assoc os-pid pid)
        val (assoc proc :pid pid :cproc cproc)
        _ (swap! tp/proc-pool assoc pid val)
        _ (reset! myproc proc)
        ch_port (async/chan)]
    (async/thread
      (println "robot bgn >>>>>>>>>>>>>>>>")
       (loop []
         (when-let [[v c] (async/alts!! [(:cout val ) (:cerr val)])
                    ;;v (async/<!! (:cout val))
                    ]
           ;;(println "v::\n" v)
           (async/>!! tout "===[out]===\n")
           (async/>!! tout {:pid pid :out v})
           (async/>!! tout "\n")
           (if (and (find-var 'user/kvs) (-> v nil? not))
             (let [kvs @(resolve 'user/kvs)
                   mm (re-matches #".*port (\d+).*" (str/trim v))]
               (println "mm::" mm)
               (when (= (count mm) 2)
                 (st-put! kvs :robot-port (get mm 1))
                 (async/>!! ch_port "on port"))
               ))
           (if-not (or (nil? v)(= c (:cerr val))) (recur))))
       (println "robot end >>>>>>>>>>>>>>>>"))
    (println "waiting ... " (async/<!! ch_port))
    {:pid pid :res "ok"}
    ))

(defn stop []
  (when (-> @myproc nil? not)
    (bp/destroy @myproc)
    ;;(reset! myproc nil)
    (try (bp/check @myproc)
         (catch Exception e "check ex!"))
    (when (find-var 'user/kvs)
      (st-delete @(resolve 'user/kvs) :robot-port))
    (bp/alive? @myproc)
    ))

(defn rbt_cfg-base [res]
  (let [cfg (twc/get-robot)
        ;;_ (println "cfg:" cfg)
        r (is_running?)
        base (:code cfg)]
    (if res (swap! res merge {:base base :running r}))
    ))

(defn rbt_dir-list [dir res]
  (let [cfg (twc/get-robot)
        code_base (fs/file (:code cfg))
        code_dir (fs/file code_base dir)
        _ (println "code_dir:" code_dir)
        ;;_ (println " exists?->" (fs/exists? code_dir))
        lst_dirs (fs/list-dir
                  code_dir
                  (fn accept [x]
                    ;;(println "x>> " (str x))
                    (and
                     (not (or
                           (str/ends-with? x "screenshots")
                           (str/ends-with? x "matches")))
                     (or (fs/directory? x) (str/ends-with? x ".robot")))))
        ]
    ;;(println "lst_dirs->" lst_dirs)
    (reset! res
            (sort
             #(and (compare (:type %1) (:type %2))(compare (:name %1) (:name %2)))
             (map #(if (fs/directory? %)
                     {:name (fs/file-name %) :type :dir}
                     {:name (fs/file-name %) :type :robot})
                  lst_dirs)))
    ))

(defn file_dt [a_file]
  (ZonedDateTime/ofInstant
              (Instant/ofEpochMilli (.lastModified a_file))
              (ZoneId/systemDefault)))

(defn output_dt [a_dir]
  (let [f_out (fs/file a_dir "output.xml")]
    (if (fs/exists? f_out)
      (let [dt (subs (str (file_dt f_out)) 0 19)
            xml (slurp f_out)
            doc (if-let [rr (re-find #"</test>\s+<doc>(.+)</doc>" xml)]
                  (get rr 1))
            dt (str dt " [Output" (if doc (str ":" doc) "") "]")
            ]
        dt)
      nil)))

(defn rbt_content [a_dir a_file res]
  (let [cfg (twc/get-robot)
        code_base (fs/file (:code cfg))
        code_dir (fs/file code_base a_dir)
        ;;_ (println "code_dir:" code_dir)
        code_file (fs/file code_dir a_file)
        ;;_ (println " exists?->" (fs/exists? code_file))
        out_dt (output_dt code_dir)
        dt (if out_dt out_dt (subs (str (file_dt code_file)) 0 19))]
    (when (fs/exists? code_file)
      (let [cnt (slurp code_file)
            b64 (-> cnt
                    (.getBytes "utf-8")
                    (#(.encodeToString (java.util.Base64/getEncoder) %)))]
        (reset! res {:content b64 :dt dt})
        ))
    ))

(defn set_v_toast [v sv sm dtl & {:keys [a_dir] :as args}]
  (let [a_dir (if (string? a_dir) (fs/file a_dir) a_dir)
        dt (output_dt a_dir)
        x {:severity sv :summary sm :detail dtl}
        x (if dt (assoc x :dt dt) x)]
    (vreset! v x)))

(defn smfn_gen_toast
  [{:keys [expr ret st sv sm dtl] :as args} & oths]
  ;;(println "args:" args)
  ;;(println "expr:" expr)
  (if @expr
    (do
      (set_v_toast ret sv sm dtl)
      nil)
    true))

(twl/defn-logged run-rf [code_dir code_file {:keys [corr_id] :as params}]
  (let [cwd (str (fs/cwd))
        abs_code (str (fs/absolutize code_dir))
        scr_dir (fs/absolutize (fs/file code_dir "screenshots"))
        _ (if-not (fs/exists? scr_dir) (fs/create-dir scr_dir))
        _ (println "scr_dir:" scr_dir)
        mth_dir (fs/absolutize (fs/file code_dir "matches"))
        _ (if-not (fs/exists? mth_dir) (fs/create-dir mth_dir))
        jar_file (fs/file (-> (get-in params [:sikulix-jar]) fs/absolutize str))
        extra-env {"VIRTUAL_ENV" (-> (:virtual-env params) fs/absolutize str)
                   "SIKULI_PY4J" "1"
                   "SIKULI_HOME" (str (fs/parent jar_file))}
        _ (println "extra-env:" extra-env)
        params (merge params
                      {:code_dir abs_code :sp fs/file-separator
                       :robot_file (fs/file-name code_file)
                       :abs_ve (get extra-env "VIRTUAL_ENV")})
        _ (println "params::" params)
        tcmds "{{abs_ve}}{{sp}}bin{{sp}}robot {{robot_file}}"
        cmds (str/split-lines (sp/render tcmds params))
        lines (atom nil)]
    (if-let [chk
             (= (->
                 (for [[idx cmd] (into (sorted-map) (zipmap (-> cmds count range) cmds))
                       :let [
                             ;;_ (tmbr/trace corr_id {:cmd-idx idx :cmd cmd})
                             args {:dir abs_code
                                   :out :string
                                   :continue false
                                   :extra-env extra-env}
                             proc (bp/process args cmd)
                             checked (bp/check proc)
                             _ (println "out::" (:out checked))
                             ;;_ (tmbr/trace corr_id {:cmd-idx idx :exit-code (:exit checked)}) ;; :out out})
                             ]
                       :when (= (:exit checked) 0)
                       ]
                   (+ idx 1)) count) (count cmds))]
      [{:status "EDITED" :name "test 123"}]
      ;;web-tmp-file
      nil)))

(defn rbt_run-rf [corr_id params]
  (println "pp:" params)
  (let [a_dir (:d params)
        a_file (str (:f params) "")
        cfg (twc/get-robot)
        code_base (fs/file (:code cfg))
        code_dir (fs/file code_base a_dir)
        code_file (fs/file code_dir a_file)
        ret (volatile! nil)
        _ (println "exists?->" (fs/exists? code_file))
        chk (some->>
             true
             (smfn_gen_toast ;; fossil server started?
              {:expr (delay
                       (not
                        (and (find-var 'user/kvs)
                             (st-get @(resolve 'user/kvs) :robot-port))))
               :ret ret :st 400 :sv "error" :sm "error robot"
               :dtl (str "Robot Server *not* starting")})
             (smfn_gen_toast ;; file existed?
              {:expr (delay (not (fs/exists? code_file)))
               :ret ret :st 406 :sv "warn" :sm "error .robot"
               :dtl (str "File (" a_file ") not existed")}))
        params (merge params cfg)
        params (merge params {:corr_id corr_id})
        ]
    (when (and (fs/exists? code_file) (not (nil? chk)))
      (try
        ;;(throw (ex-info "Testing" {:causes 123}))
        (let [steps (run-rf code_dir code_file params)]
          ;;(tmbr/debug corr_id {:x 123} steps)
          (if-not (nil? steps)
            (set_v_toast
             ret "success" (str a_file) "run ok")
            (set_v_toast
             ret "error" (str a_file) "run fail")))
        (catch Exception e
          (let [err_str (str e)
                svr_str
                (if (str/includes? err_str "Image not visible on screen")
                  "info"
                  "error")
                ]
            (tmbr/error corr_id {:err err_str})
            (set_v_toast ret svr_str "Exception" err_str :a_dir code_dir)))))
    @ret))

(defn rbt_clean-output [corr_id params]
  (println "pp:" params)
  (let [a_dir (:d params)
        a_file (str (:f params) "")
        cfg (twc/get-robot)
        code_base (fs/file (:code cfg))
        code_dir (fs/file code_base a_dir)
        code_file (fs/file code_dir a_file)
        ret (volatile! nil)
        _ (println "exists?->" (fs/exists? code_file))
        chk (some->>
             true
             (smfn_gen_toast ;; file existed?
              {:expr (delay (not (fs/exists? code_file)))
               :ret ret :st 406 :sv "warn" :sm "error .robot"
               :dtl (str "File (" a_file ") not existed")}))
        params (merge params cfg)
        params (merge params {:corr_id corr_id})
        files ["output.xml" "log.html" "report.html" "matches" "screenshots"]
        ]
    (when (and (fs/exists? code_file) (not (nil? chk)))
      (println "x..1")
      (loop [fl files]
        (when-let [f (first fl)]
          (let [ff (fs/file code_dir f)]
            (try
              (if (fs/directory? ff)
                (fs/delete-tree ff)
                (fs/delete ff))
              (catch Exception e
                  #_(println "except: " e)))
            (recur (rest fl)))))
      (set_v_toast ret "success" (str "dir " a_dir) "clean ok")
      (vswap! ret assoc :dt (subs (str (file_dt code_file)) 0 19)))
    @ret))
