(require '[tad.web.ops.fossil :as fsl] :reload-all)
(require '[tad.web.store :refer [st-get st-put! st-put st-delete]])
(require '[cheshire.core :as ches])
(require '[ring.util.codec :refer [form-decode]])
(require '[clojure.walk :refer [keywordize-keys]])
(require '[taoensso.timbre :as tmbr])

(def corr_id {:corr-id (:corr-id req)})

(def req_mth (:request-method req)) ;; :get :post

(def p_qs (:query-string req))
(def m_qs (if (nil? p_qs) {} (keywordize-keys (form-decode p_qs))))
;;(tmbr/debug corr_id {:QS m_qs})

(def is_q (= (:query-string req) "q=1"))
;;(println "req:" is_q)
;;(println "run:" (fsl/is_running?))

(def res (atom {}))
(def res_status (atom 200))

;;(tmbr/debug corr_id {:p_qs p_qs})
;;(tmbr/debug corr_id {:m_qs m_qs})

;;(def a (agent {}))

(defn proc-get []
  (cond
    (or (nil? p_qs) (= (:q m_qs) "1"))
    (let [_ (swap! res assoc :running false)
          _ (if (nil? p_qs)
              (if-not (fsl/is_running?)
                (fsl/start)
                (fsl/stop)))
          _ (swap! res assoc :running (fsl/is_running?))
          fsl-port (st-get kvs :fossil-port)]
      (when-not (nil? fsl-port)
        ;;(println "port::" fsl-port)
        (swap! res assoc :fossil-port fsl-port)
        (swap! res assoc :fossil-url (st-get kvs :fossil-url)))
      (if (:running @res)
        (let [lst (fsl/fsl_list)]
          (swap! res assoc :repos-list lst)
          (fsl/fsl_version res)))
      ) ;; 1st cond

    (and (= (:q m_qs) "stat") (:r m_qs))
    (do
      (println "X..1")
      (fsl/fsl_stat (:r m_qs) res)
      (println "X..2"))
    ) ;; cond
  )

(defn proc-post []
  (println "post:" req)
  (let [body (slurp (:body req) :encoding "UTF-8")
        params (ches/parse-string body true)
        {:keys [act repo src user]} params
        fn_act (str "fsl_" act)
        func (ns-resolve (the-ns 'tad.web.ops.fossil) (symbol fn_act))
        is_fn (try (fn? @func) (catch Exception e false))
        ]
    (println "act:" ">>>" fn_act "<<<")
    (when-not is_fn
      (reset! res {:status 400
                   :severity "error"
                   :summary "Bad Request"
                   :detail (str "no func " fn_act)}))
    (when is_fn
      (println "do act")
      (let [ret (@func corr_id params)]
        (reset! res ret)
        (if (and (map? ret) (->> (:severity ret) (contains? #{"warn" "error"})))
            (swap! res assoc :status 400))
        ))))

(cond
  (= req_mth :get) (proc-get)
  (= req_mth :post) (proc-post)
  )


(tmbr/debug corr_id {:res @res})
(if-let [status (:status @res)] (reset! res_status (:status @res)))
(tmbr/debug corr_id {:status @res_status})

{:body (-> @res ches/generate-string)
 :status @res_status
 :headers {"Content-Type" "application/json"}}
