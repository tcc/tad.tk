(require '[reagent.core :as r]
         '[reagent.dom :as rdom]
         '[re-frame.core :as rf]
         '[clojure.walk :refer [keywordize-keys]]
         '[clojure.string :as cs]
         '[ajax.core :refer [GET POST] :as ajax])

(def Button js/primereact.Button)
(def SelectButton js/primereact.SelectButton)

(def Tree js/primereact.Tree)
(def Toast js/primereact.Toast)

(def TabView js/primereact.TabView)
(def TabPanel js/primereact.TabPanel)
(def InputTextarea js/primereact.InputTextarea)

(def Chip js/primereact.Chip)
(def Tag js/primereact.Tag)

(def Dialog js/primereact.Dialog)
(def ProgressSpinner js/primereact.ProgressSpinner)

(def MultiSelect js/primereact.MultiSelect)

(defonce options (atom ["Off", "On"]))
(defonce prm_url (atom nil))
(defonce prm_port (atom nil))
(defonce pgw_url (atom nil))
(defonce pgw_port (atom nil))
(def repos_list (r/atom {}))

(def toast-ref (atom nil))

(rf/reg-event-fx ::sw-ps (fn [{:keys [db]} _] {:db (update db :sw-ps (fnil not true))}))
(rf/reg-event-fx ::ps-on (fn [{:keys [db]} _] {:db (assoc db :sw-ps true)}))
(rf/reg-event-fx ::ps-off (fn [{:keys [db]} _] {:db (assoc db :sw-ps false)}))
(rf/reg-sub ::my-sw-ps (fn [db] (:sw-ps db)))

(rf/reg-event-fx ::sw-gw (fn [{:keys [db]} _] {:db (update db :sw-gw (fnil not true))}))
(rf/reg-event-fx ::gw-on (fn [{:keys [db]} _] {:db (assoc db :sw-gw true)}))
(rf/reg-event-fx ::gw-off (fn [{:keys [db]} _] {:db (assoc db :sw-gw false)}))
(rf/reg-sub ::my-sw-gw (fn [db] (:sw-gw db)))

(def svc_items [{:name "Fossil" :code "fsl"} {:name "Robot" :code "rbt"}])
(def svc_vals (r/atom []))
(def c2s (reduce into {} (map #(array-map (get % :code) %) svc_items)))

(defn fn_error_hnd [res]
  (let [{:keys [status status-text failure]} res
        el @toast-ref]
    (when failure 
      (if-not el
        (js/alert (str "ERR: " res))
        (.show el (clj->js {:severity "error" :detail (str res)}))))
   ))

(defn h_fn_mnt-svc [res]
  (if-let [r (:running res)]
    (do (println "p-on")(rf/dispatch [::gw-on]))
    (do (println "p-off")(rf/dispatch [::gw-off])))
  (when-let [ms (:mnt-svc res)]
    (reset! svc_vals (vec (map #(get c2s %) ms)))))

(defn get-mnt-svc []
  (try
    (ajax/GET "/c/bb/prom.bb?q=mntsvc"
              {:handler h_fn_mnt-svc
               :response-format :json :keywords? true
               :error-handler #(println "error::" %)})
  (catch :default e
    (println "excep-->" e))))

(get-mnt-svc)

(defn h_fn_basic [response]
  (let [{:keys [running prm-url prm-port pgw-url pgw-port failure]} response]
    (reset! prm_url prm-url)
    (reset! prm_port prm-port)
    (reset! pgw_url pgw-url)
    (reset! pgw_port pgw-port)
    (println "web::" @prm_url)
    (println "port::" @prm_port)
    (when failure (fn_error_hnd response))
    (if running
      (rf/dispatch [::gw-on])
      (rf/dispatch [::gw-off])
      )
    ))

(defn fn-switch [e]
  (let [_ (println "fn-switch::" e)
        res_w (ajax/GET "/c/bb/prom.bb"
                        {:handler h_fn_basic
                         :error-handler h_fn_basic
                         :response-format :json
                         :keywords? true})
        _ (println "fn-switch..end")
        ]
    ;;(println "123 ... " res)
    )
  )

(defn fn-switch-gw [e]
  (let [my-switch-gw (rf/subscribe [::my-sw-gw])]
    (if @my-switch-gw
      (do (println "On") (rf/dispatch [::gw-off]))
      (do (println "Off")
          (reset! svc_vals svc_items)
          (println "svc_vals:" @svc_vals)
          (rf/dispatch [::gw-on]))))
  #_(let [;;_ (println "fn-switch-gw::" e)
        res_w (ajax/GET "/c/bb/robot.bb"
                        {:handler h_fn_basic
                         :error-handler h_fn_basic
                         :response-format :json
                         :keywords? true})
        ;;_ (println "fn-switch-gw..end")
        ]
    ;;(println "123 ... " res)
    )
  )

(defn fn-switch-ps [e]
  (let [my-switch-ps (rf/subscribe [::my-sw-ps])]
    (if @my-switch-ps
      (do (println "On") (rf/dispatch [::ps-off]))
      (do (println "Off") (rf/dispatch [::ps-on]))))
  #_(let [;;_ (println "fn-switch-ps::" e)
        res_w (ajax/GET "/c/bb/robot.bb"
                        {:handler h_fn_basic
                         :error-handler h_fn_basic
                         :response-format :json
                         :keywords? true})
        ;;_ (println "fn-switch-ps..end")
        ]
    ;;(println "123 ... " res)
    )
  )

(defn fn-select-svc [e]
  (if-not (or (list? e) (vector? e))
    (let [svc (js->clj (.-value e) :keywordize-keys true)
          lst (vec (map #(:code %) svc))]
      (reset! svc_vals svc)
      (fn-select-svc lst))
    (let [params {:act "monitoring" :lst e}]
      (println "params:" params)
      (ajax/POST "/c/bb/prom.bb" {:params params
                                  :format :json
                                  :response-format :json
                                  :keywords? true
                                  :handler #(do
                                              #_(run-dlg-close)
                                              (uni-handler %))
                                  :error-handler #(do
                                                    #_(run-dlg-close)
                                                    (uni-handler %)
                                                    (fn_error_hnd %))})
      )))

(defn my-component []
  (let [my-switch-ps (rf/subscribe [::my-sw-ps])
        my-switch-gw (rf/subscribe [::my-sw-gw])]
    [:div
     [:h2 "Prometheus"]
     [:p
      [:h4 "Prom Server & Pushgateway"]
      [:> Toast {:ref #(reset! toast-ref %)}]
      [:div {:id "mega-div"}]
      [:> SelectButton {:value (if @my-switch-gw "On" "Off")
                        :on-change fn-switch
                        :options @options
                        :class "mb-2"
                        }]
      (if @my-switch-gw
        [:> Button {:label "Prom Graph" :icon "pi pi-chart-bar" :severity "info"
                    :on-click #(when @prm_url
                                 (.open
                                  js/window
                                  (str @prm_url "/query?g0.expr=server_status&g0.show_tree=0&g0.tab=graph&g0.range_input=1h&g0.res_type=auto&g0.res_density=medium&g0.display_mode=stacked&g0.y_axis_min=0&g0.show_exemplars=0")
                                  "_blank"))}
         ])
      [:span {:class "w-100"}]
      [:label {:class "font-bold block"} "Monitoring Serivces:"]
      [:> MultiSelect {:optionLabel "name"
                       :options svc_items
                       :value @svc_vals
                       :on-change fn-select-svc
                       :display "chip"
                       :class "w-full md:w-20rem"}
       ]
      ]
     
     #_[:p
      [:h4 "Prometheus Server"]
      [:> SelectButton {:value (if @my-switch-ps "On" "Off")
                        :on-change fn-switch-ps
                        :options @options
                        }]]
     ]))

(rdom/render [my-component] (.getElementById js/document "main"))
