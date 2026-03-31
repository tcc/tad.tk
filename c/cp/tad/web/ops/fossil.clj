(ns tad.web.ops.fossil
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
            [cheshire.core :as ches]
            [tad.web.store :refer [st-get st-put! st-put st-delete]]
            [tad.core.proc :as tp]
            [tad.web.logging :as twl]
            [tad.web.config :as twc]
            )
  #_(:import [java.net URLDecoder URLEncoder]))


(defonce myproc (atom nil))

(def fsl_cmd
  (if-let [fb (get-in (twc/get-config) [:fossil :cmd])] fb "fossil"))
(def fsl_base
  (if-let [fb (get-in (twc/get-config) [:fossil :base])] fb "r"))
(def svr_cmd (atom (str fsl_cmd " server --repolist " fsl_base)))
(def tout (tp/writer-chan *out*))

(defn is_running? []
  ;;(tmbr/info ">>>fsl proc: " (str @myproc))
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
      (println "thread bgn >>>>>>>>>>>>>>>>")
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
                 (st-put! kvs :fossil-port (get mm 1))
                 (st-put! kvs :fossil-url (str "http://127.0.0.1:" (get mm 1)))
                 (async/>!! ch_port "got port"))
               ))
           (if-not (or (nil? v)(= c (:cerr val))) (recur))))
       (println "thread end >>>>>>>>>>>>>>>>"))
    (println "waiting ... " (async/<!! ch_port))
    {:pid pid :res "ok"}
    ))

(defn stop []
  (when (-> @myproc nil? not)
    (bp/destroy @myproc)
    (try (bp/check @myproc)
         (catch Exception e "check ex!"))
    (when (find-var 'user/kvs)
      (st-delete @(resolve 'user/kvs) :fossil-url)
      (st-delete @(resolve 'user/kvs) :fossil-port))
    (bp/alive? @myproc)
    ))

(defn fsl_version [res]
  (let [cmd (str fsl_cmd " version")
        proc (bp/process {:out :string :continue false} cmd)
        out (if (= (:exit @proc) 0) (str/trim (:out @proc)))]
    (if-not (nil? out)
      (swap! res assoc :fossil-version out))))

(defn fsl_stat [repo res]
  (let [cmd (str fsl_cmd " json stat -f -R " fsl_base "/" repo ".fossil")
        proc (try
               (bp/process {:out :string :continue false} cmd)
               (catch Exception e nil))
        out (if (and proc (= (:exit @proc) 0)) (str/trim (:out @proc)))
        ret_m (ches/parse-string out true)
        sqliteVersion (get-in ret_m [:payload :sqlite :version])
        stat (if sqliteVersion
               (assoc (dissoc (:payload ret_m) :sqlite) :sqliteVersion sqliteVersion))]
    ;;(println "cmd:" cmd)
    ;;(println "stat:" stat)
    (if (and stat res) (swap! res merge stat))
    ))

(defn fsl_list []
  (let [lst (filter
             #(-> % fs/file-name (str/starts-with? "_") not)
             (fs/glob fsl_base "*fossil"))
        res (sort
             (map #(-> % fs/file-name (str/split #"\.") (get 0)) lst))]
    res))


(defmacro set_v_toast [v sv sm dt]
  `(vreset! ~v {:severity ~sv :summary ~sm :detail ~dt}))

(defn asterisk [dir]
  (map #(-> % str
            (str/split (re-pattern fs/file-separator)) last)
       (fs/list-dir dir)))

(twl/defn-logged commit-repo [{:keys [corr_id repo-name cmnt] :as params}]
  (let [cwd (str (fs/cwd))
        m_repo params
        {:keys [base-dir src]} m_repo
        ;;base-dir (str (fs/file base-dir))
        ;;src (str (fs/file src))
        abs_base-dir (str (fs/absolutize base-dir))
        abs_src (str (fs/absolutize src))
        ;;base-dir (if (= base-dir abs_base-dir) base-dir abs_base-dir)
        ;;src (if (= src abs_src) src abs_src)
        m_repo (merge m_repo
                      {:src abs_src :base-dir abs_base-dir
                       :sp fs/file-separator})
        tcmds "fossil open {{base-dir}}{{sp}}_{{repo-name}}.fossil -k --workdir {{src}}
fossil addremove
fossil commit -m \"{{cmnt}}\"
fossil close"
        cmds (str/split-lines (sp/render tcmds m_repo))
        rets (atom nil)
        ]
    (if-let [chk
             (= (->
                 (for [[idx cmd] (into (sorted-map) (zipmap (-> cmds count range) cmds))
                       :let [
                             ;;_ (tmbr/trace corr_id {:cmd-idx idx :cmd cmd})
                             _ (println "cmd->" cmd)
                             args {:dir src :out :string :continue false}
                             proc (bp/process args cmd)
                             checked (bp/check proc)
                             ;;_ (tmbr/trace corr_id {:cmd-idx idx :exit-code (:exit checked)}) ;; :out out})
                             out (if (= (:exit checked) 0) (str/trim (:out checked)))
                             _ (println "out->" out)
                             nv (re-find (re-matcher #"New_Version: ([0-9a-z]+)" out))
                             _ (if-not (nil? nv) (reset! rets (subs (get nv 1) 0 10)))
                             ]
                       ;;:when (= (:exit checked) 0)
                       ]
                   (+ idx 1)) count) (count cmds))]
      ;;[{:status "EDITED" :name "test 123"}]
      @rets
      nil)))

(twl/defn-logged differ-repo [{:keys [corr_id repo-name] :as params}]
  (let [cwd (str (fs/cwd))
        m_repo params
        {:keys [base-dir src]} m_repo
        ;;base-dir (str (fs/file base-dir))
        ;;src (str (fs/file src))
        abs_base-dir (str (fs/absolutize base-dir))
        abs_src (str (fs/absolutize src))
        ast (str/join " " (asterisk src))
        ;;base-dir (if (= base-dir abs_base-dir) base-dir abs_base-dir)
        ;;src (if (= src abs_src) src abs_src)
        m_repo (merge m_repo
                      {:src abs_src :base-dir abs_base-dir
                       :sp fs/file-separator})
        tcmds "fossil open {{base-dir}}{{sp}}_{{repo-name}}.fossil -k --workdir {{src}}
fossil changes --differ
fossil close -f"
        cmds (str/split-lines (sp/render tcmds m_repo))
        lines (atom nil)]
    (if-let [chk
             (= (->
                 (for [[idx cmd] (into (sorted-map) (zipmap (-> cmds count range) cmds))
                       :let [
                             _ (tmbr/trace corr_id {:cmd-idx idx :cmd cmd})
                             cmd (if (and (not= ast "")
                                          (str/includes? cmd " *"))
                                   (str/replace cmd
                                                (re-pattern " \\*")
                                                (str " " ast))
                                   cmd)
                             ;;_ (println "cmd->" cmd)
                             args {:dir src :out :string :continue false}
                             proc (bp/process args cmd)
                             checked (bp/check proc)
                             _ (tmbr/trace corr_id {:cmd-idx idx :exit-code (:exit checked)}) ;; :out out})
                             out (if (= (:exit checked) 0) (str/trim (:out checked)))
                             _ (println "out->" out)
                             _ (if (and (str/includes? cmd "changes --differ")
                                        out
                                        (> (count out) 0))
                                 (reset! lines (str/split-lines out)))
                             ]
                       :when (= (:exit checked) 0)]
                   (+ idx 1)) count) (count cmds))]
      ;;[{:status "EDITED" :name "test 123"}]
      (into [] (map #(let [[s,n] (str/split % #"\s+")] {:status s :name n}) @lines))
      nil)))

(twl/defn-logged diff-file [{:keys [corr_id repo-name] :as params}]
  (let [cwd (str (fs/cwd))
        m_repo params
        {:keys [base-dir src]} m_repo
        ;;base-dir (str (fs/file base-dir))
        ;;src (str (fs/file src))
        abs_base-dir (str (fs/absolutize base-dir))
        abs_src (str (fs/absolutize src))
        ;;base-dir (if (= base-dir abs_base-dir) base-dir abs_base-dir)
        ;;src (if (= src abs_src) src abs_src)
        cid10 (subs (:corr-id corr_id) 0 8)
        tmp-dir (str "var" fs/file-separator "tmp")
        abs_tmp-dir (str (fs/absolutize tmp-dir))
        _ (fs/create-dirs abs_tmp-dir)
        web-tmp-file (str "/" (str/join "/" ["var" "tmp" cid10]) ".html")
        _ (println "web-tmp-file:" web-tmp-file)
        m_repo (merge m_repo
                      {:src abs_src :base-dir abs_base-dir
                       :sp fs/file-separator
                       ;;:cwd cwd :cid10 cid10 :tmp-dir abs_tmp-dir
                       })
        tcmds "fossil open {{base-dir}}{{sp}}_{{repo-name}}.fossil -k --workdir {{src}}
fossil diff --webpage -y {{file-name}}
fossil close -f"
        cmds (str/split-lines (sp/render tcmds m_repo))
        lines (atom nil)]
    (if-let [chk
             (= (->
                 (for [[idx cmd] (into (sorted-map) (zipmap (-> cmds count range) cmds))
                       :let [
                             _ (tmbr/trace corr_id {:cmd-idx idx :cmd cmd})
                             args {:dir src :out :string :continue false}
                             args (if (str/includes? cmd "diff --webpage")
                                    (merge args {:out :write :out-file (str (fs/file abs_tmp-dir (str cid10 ".html")))})
                                    (assoc args :out :string))
                             proc (bp/process args cmd)
                             checked (bp/check proc)
                             _ (tmbr/trace corr_id {:cmd-idx idx :exit-code (:exit checked)}) ;; :out out})
                             _ (comment
                             out (if (and (= (:exit checked) 0)
                                          (= (:out args) :string))
                                   (str/trim (:out checked)))
                             _ (println "out->" out)
                             )
                             ]
                       :when (= (:exit checked) 0)]
                   (+ idx 1)) count) (count cmds))]
      ;;[{:status "EDITED" :name "test 123"}]
      web-tmp-file
      nil)))

(twl/defn-logged create-pairs [{:keys [corr_id repo] :as params}]
  (let [cwd (str (fs/cwd))
        m_repo (twc/get-repo repo)
        {:keys [base-dir src]} m_repo
        ;;base-dir (str (fs/file base-dir))
        ;;src (str (fs/file src))
        abs_base-dir (str (fs/absolutize base-dir))
        abs_src (str (fs/absolutize src))
        ast (str/join " " (asterisk src))
        ;;base-dir (if (= base-dir abs_base-dir) base-dir abs_base-dir)
        ;;src (if (= src abs_src) src abs_src)
        m_repo (merge m_repo
                      {:src abs_src :base-dir abs_base-dir
                       :sp fs/file-separator
                       :fsl-port
                       (st-get @(resolve 'user/kvs) :fossil-port)})
        tcmds "fossil init {{base-dir}}{{sp}}{{repo-name}}.fossil -A {{user}} --project-name {{repo-name}}
fossil user password {{user}} {{pass}} -R {{base-dir}}{{sp}}{{repo-name}}.fossil
fossil interwiki edit {{repo-name}} --base \"http://127.0.0.1:{{fsl-port}}/{{repo-name}}\" --hash \"/info/\" -wiki \"/wiki?name=\" -R {{base-dir}}{{sp}}{{repo-name}}.fossil
fossil wiki create {{repo-name}} -R {{base-dir}}{{sp}}{{repo-name}}.fossil
fossil clone -A {{user}} --save-http-password http://{{user}}:{{pass}}@127.0.0.1:{{fsl-port}}/{{repo-name}} {{base-dir}}{{sp}}_{{repo-name}}.fossil
fossil user password {{user}} {{pass}} -R {{base-dir}}{{sp}}_{{repo-name}}.fossil
fossil open {{base-dir}}{{sp}}_{{repo-name}}.fossil -k --workdir {{src}}
fossil settings ignore-glob \"w/*,*.*~,*#*.clj*#,*#*.bb*#\"
fossil settings binary-glob \"*.jpg,*.png,*.zip,*.pdf\" --global
fossil add *
fossil commit -m \"init 1st commit\" --allow-empty
fossil close"
        cmds (str/split-lines (sp/render tcmds m_repo))]
    (if-let [chk
             (= (->
                 (for [[idx cmd] (into (sorted-map) (zipmap (-> cmds count range) cmds))
                       :let [r_cmd (some->
                                    cmd
		                    (str/replace #"( user password) (.+)"
                                                 "$1 ...[REDACTED]")
		                    (str/replace #"( clone) (.+)"
                                                 "$1 ...[REDACTED]"))
                             _ (tmbr/trace corr_id {:cmd-idx idx :cmd r_cmd})
                             cmd (if (and (not= ast "")
                                          (str/includes? cmd " *"))
                                   (str/replace cmd
                                                (re-pattern " \\*")
                                                (str " " ast))
                                   cmd)
                             ;;_ (println "cmd->" cmd)
                             args {:dir src :out :string :continue false}
                             args (if (str/includes? cmd (str "wiki create " repo))
                                    (assoc args :in "created by tad.web")
                                    args)
                             proc (bp/process args cmd)
                             checked (bp/check proc)
                             _ (tmbr/trace corr_id {:cmd-idx idx :exit-code (:exit checked)}) ;; :out out})
                             out (if (= (:exit checked) 0)
                                   (str/trim (:out checked)))]
                       :when (= (:exit checked) 0)]
                   (+ idx 1)) count) (count cmds))]
      params
      nil)))

(defn smfn_gen_toast
  [{:keys [expr ret st sv sm dt] :as args} & oths]
  ;;(println "args:" args)
  ;;(println "expr:" expr)
  (if @expr
    (do
      (set_v_toast ret sv sm dt)
      nil)
    true))

(defn fsl_add-new-repo [corr_id params]
  (println "pp:" params)
  (let [{:keys [act repo src user]} params
        ret (volatile! nil)
        chk (some->>
             true
             (smfn_gen_toast ;; fossil server started?
              {:expr (delay
                       (not
                        (and (find-var 'user/kvs)
                             (st-get @(resolve 'user/kvs) :fossil-port))))
               :ret ret :st 400 :sv "error" :sm "error fossil"
               :dt (str "Fossil Server *not* starting")})
             (smfn_gen_toast ;; repo already existed?
              {:expr (delay (not (nil? (twc/get-repo repo))))
               :ret ret :st 409 :sv "warn" :sm "error name"
               :dt (str "Repo (" repo ") existed")})
             (smfn_gen_toast ;; check src-dir is existing
              {:expr (delay (or (= src nil) (= src "")
                                (-> src fs/exists? not)))
               :ret ret :st 406 :sv "warn" :sm "error src"
               :dt (str "Dir (" src ") not found")})
             (smfn_gen_toast ;; check user is existing
              {:expr (delay (not (or (= user "") (-> user twc/is-user))))
               :ret ret :st 412 :sv "warn" :sm "error user"
               :dt (str "User (" user ") not found")})
             )
        params (if (= user "") (dissoc params :user) params)
        params (merge params {:dir (:src params) :corr_id corr_id})
        ]
    ;;(tmbr/debug corr_id {:chk  chk})
    (when-not (nil? chk)
      (try
        ;;(throw (ex-info "Testing" {:causes 123}))
        (let [steps (some->>
                     params
                     twc/smfn_add-to-fsl
                     create-pairs)]
          ;;(tmbr/debug corr_id {:x 123} steps)
          (if-not (nil? steps)
            (set_v_toast
             ret "success" (str "repo: " repo) "create ok")
            (set_v_toast
             ret "error" (str "repo: " repo) "create fail")))
        (catch Exception e
          (do
            (tmbr/error corr_id {:err (str e)})
            (set_v_toast ret "error" "Exception" (str e))))))
    @ret))

(defn fsl_differ-repo [corr_id {:keys [repo]}]
  (println "differ repo:" repo)
  (let [params (twc/get-repo repo)
        _ (println "params:" params)
        ret (volatile! nil)
        chk (some->>
             true
             (smfn_gen_toast ;; fossil server started?
              {:expr (delay
                       (not
                        (and (find-var 'user/kvs)
                             (st-get @(resolve 'user/kvs) :fossil-port))))
               :ret ret :st 400 :sv "error" :sm "error fossil"
               :dt (str "Fossil Server *not* starting")})
             (smfn_gen_toast ;; repo existed?
              {:expr (delay (nil? params))
               :ret ret :st 406 :sv "warn" :sm "error repo"
               :dt (str "Repo (" repo ") not existed")}))
        params (merge params {:dir (:src params) :corr_id corr_id})
        ]
    (when-not (nil? chk)
      (try
        ;;(throw (ex-info "Testing" {:causes 123}))
        (let [steps (differ-repo params)]
          ;;(tmbr/debug corr_id {:x 123} steps)
          (if-not (nil? steps)
            (vreset! ret steps)
            (set_v_toast
             ret "error" (str "repo: " repo) "differ fail")))
        (catch Exception e
          (do
            (tmbr/error corr_id {:err (str e)})
            (set_v_toast ret "error" "Exception" (str e))))))
    @ret))

(defn fsl_commit-repo [corr_id {:keys [repo cmnt] :as args}]
  (println "commit args:" args)
  (let [params (twc/get-repo repo)
        _ (println "params:" params)
        ret (volatile! nil)
        chk (some->>
             true
             (smfn_gen_toast ;; fossil server started?
              {:expr (delay
                       (not
                        (and (find-var 'user/kvs)
                             (st-get @(resolve 'user/kvs) :fossil-port))))
               :ret ret :st 400 :sv "error" :sm "error fossil"
               :dt (str "Fossil Server *not* starting")})
             (smfn_gen_toast ;; repo existed?
              {:expr (delay (nil? params))
               :ret ret :st 406 :sv "warn" :sm "error repo"
               :dt (str "Repo (" repo ") not existed")}))
        params (merge params {:dir (:src params) :corr_id corr_id :cmnt cmnt})
        ]
    (when-not (nil? chk)
      (try
        ;;(throw (ex-info "Testing" {:causes 123}))
        (let [steps (commit-repo params)]
          ;;(tmbr/debug corr_id {:x 123} steps)
          (if-not (nil? steps)
            (set_v_toast
             ret "success" (str "repo: " repo) (str "commit: " steps " done"))
            (set_v_toast
             ret "error" (str "repo: " repo) "commit fail")))
        (catch Exception e
          (do
            (tmbr/error corr_id {:err (str e)})
            (set_v_toast ret "error" "Exception" (str e))))))
    @ret))

(defn fsl_diff-file [corr_id {:keys [repo file-name] :as args}]
  (println "diff args:" args)
  (let [params (twc/get-repo repo)
        _ (println "params:" params)
        ret (volatile! nil)
        chk (some->>
             true
             (smfn_gen_toast ;; fossil server started?
              {:expr (delay
                       (not
                        (and (find-var 'user/kvs)
                             (st-get @(resolve 'user/kvs) :fossil-port))))
               :ret ret :st 400 :sv "error" :sm "error fossil"
               :dt (str "Fossil Server *not* starting")})
             (smfn_gen_toast ;; repo existed?
              {:expr (delay (nil? params))
               :ret ret :st 406 :sv "warn" :sm "error repo"
               :dt (str "Repo (" repo ") not existed")}))
        params (merge params {:dir (:src params) :corr_id corr_id
                              :file-name file-name})
        ]
    (when-not (nil? chk)
      (try
        ;;(throw (ex-info "Testing" {:causes 123}))
        (let [steps (diff-file params)
              _ (println "steps->" steps)]
          ;;(tmbr/debug corr_id {:x 123} steps)
          (if-not (nil? steps)
            (vreset! ret steps)
            (set_v_toast
             ret "error" (str "repo: " repo) "commit fail")))
        (catch Exception e
          (do
            (tmbr/error corr_id {:err (str e)})
            (set_v_toast ret "error" "Exception" (str e))))))
    @ret))
    
