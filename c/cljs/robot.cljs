(require '[reagent.core :as r]
         '[reagent.dom :as rdom]
         '[re-frame.core :as rf]
         '[clojure.walk :refer [keywordize-keys]]
         '[clojure.string :as cs]
         '[ajax.core :refer [GET POST] :as ajax]
         '[promesa.core :as p])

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

(defonce options (atom ["Off", "On"]))
(defonce robot_port (atom nil))
(def repos_list (r/atom {}))

(def toast-ref (atom nil))

(rf/reg-event-fx ::sw-py (fn [{:keys [db]} _] {:db (update db :sw-py (fnil not true))}))
(rf/reg-event-fx ::turn-on (fn [{:keys [db]} _] {:db (assoc db :sw-py true)}))
(rf/reg-event-fx ::turn-off (fn [{:keys [db]} _] {:db (assoc db :sw-py false)}))
(rf/reg-sub ::my-sw-py (fn [db] (:sw-py db)))

(def rf_tree-data [{:key "0" :label "root" :leaf false :icon "pi pi-inbox pi-fw" :expanded true}])
(def rf_main (r/atom rf_tree-data))
(def rf_loading (r/atom false))

(def rf_is_output (r/atom false))
(def rf_code (r/atom "n/a"))
(def rf_file (r/atom nil))
(def rf_base (r/atom nil))
(def rf_dir (r/atom ""))
(def rf_dt (r/atom ""))

(defn h_fn_base [res]
  (if-let [r (:running res)]
    (do (println "r-on")(rf/dispatch [::turn-on]))
    (do (println "r-off")(rf/dispatch [::turn-off])))
  (if-let [b (:base res)]
    (reset! rf_base b)))

(defn get-base-dir []
  (let [px (p/deferred)]
    (ajax/GET "/c/bb/robot.bb?q=base"
            {:handler #(do (h_fn_base %)(p/resolve! px "xxx"))
             :response-format :json :keywords? true
             :error-handler #(println "error::" %)})
    (p/delay 2000)
    px))

(defn update-dt [dt]
  (when dt
        (reset! rf_is_output (str/includes? dt "Output"))
        (reset! rf_dt dt)))

(defn uni-handler [res]
  (let [;;_ (println "uni:" (-> res :response))
        ret (-> res :response)
        ret (if ret ret res)
        el @toast-ref]
    (if (and (:severity ret) el)
      (do
        (.show el (clj->js ret))
        (when (->> (:severity ret) (contains? #{"success" "info"}))
          (println "success!")
          (update-dt (:dt ret))
          )))))

(defn full-names [p_key p_da]
  (loop [kl (map #(int %)(str/split p_key #"-"))
	 da p_da 
	 res []] 
    (let [;;_ (println " ::kl->" kl)
          ;;_ (println " ::da->" da)
          k1 (first kl)
	  kr (rest kl)
	  k1e (get-in da [k1])
	  kre (:children k1e)
	  _res (conj res (:label k1e))
          ;;_ (println " ::res->" _res)
	  ]
      (if (and kre kr (-> kr count (> 0)))
	(recur kr kre _res)
	_res)
      ))
  )

(defn fn_expand [curr_key res]
  (let [child_nodes (vec (map-indexed
                          (fn [i e] {:key (str curr_key "-" i)
                                     :label (get e "name")
                                     :leaf (not= (get e "type") "dir")})
                          res))
        ks (mapcat #(conj [] % :children) (map #(int %) (str/split curr_key #"-")))]
    (swap! rf_main #(update-in @rf_main ks :children child_nodes))
    (reset! rf_loading false)
    ))

;; by #AI-ms-copilot 2026-02-03
(defn base64-decode-unicode [s]
  (let [binary-str (js/atob s)
        bytes (js/Uint8Array.
               (clj->js (map #(.charCodeAt %) (seq binary-str))))
        decoder (js/TextDecoder. "utf-8")]
    (.decode decoder bytes)))

(defn fn_content [a_dir a_file res]
  (let [res_dt (get res "dt")
        res_cnt (get res "content")
        cnt (base64-decode-unicode res_cnt)
        a_dir (if (> (count a_dir) 0) (str a_dir "/") a_dir)
        ]
    (when cnt
      (reset! rf_dir a_dir)
      (reset! rf_file a_file)
      (update-dt res_dt)
      (reset! rf_code cnt)
      )
    ))

(defn fn_error_hnd [res]
  (let [{:keys [status status-text failure]} res
        el @toast-ref]
    (when failure 
      (if-not el
        (js/alert (str "ERR: " res))
        (.show el (clj->js {:severity "error" :detail (str res)}))))
   ))

(defn rf_on-node-expand [event]
  (let [node (.-node event)
	key (.-key node)
	children (.-children node)]
    (if (nil? children)
      (let [curr_key (.-key node)
            names (rest (full-names curr_key @rf_main))
            ;;_ (println "names=>" names)
            next_dir (str/join "/" names)
            code_url (str "/c/bb/robot.bb?d=" next_dir)]
	;;(js/console.log (str "children: " children))
	(reset! rf_loading true)
        (ajax/GET code_url {:handler (partial fn_expand curr_key)
                            :error-handler #(do (fn_error_hnd %)(reset! rf_loading false))})
	)
      )))

(defn fn_expand_first []
  (let [curr_key "0"
        names [] #_(rest (full-names curr_key @rf_main))
        next_dir (str/join "/" names)
        code_url (str "/c/bb/robot.bb?d=" next_dir)
        _ (println "code_url=> " code_url)
        ]
    (ajax/GET code_url {:handler (do #_((partial fn_expand curr_key) %)(println "done => " @rf_main))})
  ))

(defn rf_on-select [event]
  (let [curr_key (.-value event)
        ks (rest (mapcat #(conj [:children] %) (map #(int %)(str/split curr_key #"-"))))
	curr (get-in @rf_main ks)
	code_url nil]
    (when (:leaf curr)
      (let [names (rest (full-names curr_key @rf_main))
            ;;_ (println "names->" (str/join "/" names))
            a_dir (str/join "/" (drop-last names))
            a_file (last names)
            code_url (str "/c/bb/robot.bb?d=" a_dir "&f=" a_file)]
        (ajax/GET code_url {:handler (partial fn_content a_dir a_file)
                            :error-handler fn_error_hnd})
        ))
    ))

(defn h_fn_basic [response]
  (let [{:keys [running robot-port failure]} response]
    (reset! robot_port robot-port)
    (println "port::" @robot_port)
    (when failure (fn_error_hnd response))
    (if running
      (rf/dispatch [::turn-on])
      (rf/dispatch [::turn-off]))
    ))

(defn ^:async fn-switch [e]
  (let [res (try 
              (await (-> (await (js/fetch "/c/bb/robot.bb"))
                         .json
                         (js->clj :keywordize-keys true)))
              (catch :default e
                ;;(println "Invalid JSON:" (.-message e))
                {:status 0, :status-text (.-message e), :failure :failed}))]
     ;;(println "res>> " res)
     (h_fn_basic res)
     (reset! rf_file nil)
     (reset! rf_code "n/a")
     (reset! rf_dt "")
     (reset! rf_is_output false)
    ))

(defn run-dlg-close []
  (prn "run-close")
  (rdom/render nil (.getElementById js/document "mega-div")))

(defn run-dlg-show []
  (let [cmpn
        (fn []
          [:> Dialog {:header "Waiting"
                      :visible true
                      ;;:on-hide repo-form-close
                      }
           [:div
            [:> ProgressSpinner]
            [:div {:class "w-100"}]
            #_[:button {:on-click run-dlg-close
                      :class "btn btn-primary ms-2"} "Cancel"]
            
            ]
           ])]
    (prn "run-show")
    (rdom/render [cmpn] (.getElementById js/document "mega-div"))
    ))

(defn fn-run []
  (let [params {:act "run-rf" :d @rf_dir :f @rf_file}]
    (println "params:" params)
    #_(run-dlg-show)
    (ajax/POST "/c/bb/robot.bb" {:params params
                                 :format :json
                                 :response-format :json
                                 :keywords? true
                                 :handler #(do
                                             #_(run-dlg-close)
                                             (uni-handler %)
                                             #_(reset! rf_is_output true))
                                 :error-handler #(do
                                                   (fn_error_hnd %)
                                                   (run-dlg-close)                                                   (run-dlg-close)
                                                   (uni-handler %))})
    ;;(reset! rf_is_output true)
    ))

(defn current-url-path []
  (str
   (if (cs/starts-with? @rf_base "/") "" "/")
   @rf_base
   "/"
   @rf_dir))

(defn fn-clean []
  (let [params {:act "clean-output" :d @rf_dir :f @rf_file}]
    (println "params:" params)
    (ajax/POST "/c/bb/robot.bb" {:params params
                                 :format :json
                                 :response-format :json
                                 :keywords? true
                                 :handler uni-handler
                                 :error-handler #(do 
                                                   (fn_error_hnd %)
                                                   (uni-handler %))})
    ))

(defn my-component []
  (let [my-switch (rf/subscribe [::my-sw-py])]
    [:div
     [:h2 "Robot Framework"]
     [:p
      [:> Toast {:ref #(reset! toast-ref %)}]
      [:div {:id "mega-div"}]
      [:> SelectButton {:value (if @my-switch "On" "Off")
                        :on-change fn-switch
                        :options @options
                        ;;:tooltip "robot python server on/off"
                        ;;:tooltipOptions {:position "left"}
                        }]]
     [:div {:class "container-xl bd-gutterx mt-3x my-md-4 bd-layout p-0 m-0"}
      [:aside {:class "bd-sidebar"}
       [:> Tree
        {:class "w-full md:w-10rem"
         ;;:style {:padding "0"}
         :value @rf_main
         :onExpand rf_on-node-expand
         :onSelectionChange rf_on-select
         :selectionMode "single"
         :loading @rf_loading}]]
      [:div
       [:div {:class "bd-content"}
        [:> TabView
         [:> TabPanel {:header "Robot"}
          [:div {:class "mb-2"}
           [:> Button {:label "Run"
                       :on-click fn-run
                       :icon "pi pi-play"
                       :class "btn btn-primary"
                       :size "small"}]
           [:> Button {:label "output 🔗"
                       :on-click #(.open js/window
                                         (str (current-url-path) "output.xml")
                                         "_blank")
                       :disabled (not @rf_is_output)
                       :severity "info"
                       :class "ms-5 bg-light"
                       :style {:font-size "0.8rem"}}]
           [:> Button {:label "log 🔗"
                       :on-click #(.open js/window
                                         (str (current-url-path) "log.html")
                                         "_blank")
                       :disabled (not @rf_is_output)
                       :severity "info"
                       :class "bg-light"
                       :style {:font-size "0.8rem"}}]
           [:> Button {:label "report 🔗"
                       :on-click #(.open js/window
                                         (str (current-url-path) "report.html")
                                         "_blank")
                       :disabled (not @rf_is_output)
                       :severity "info"
                       :class "bg-light"
                       :style {:font-size "0.8rem"}}]
           [:> Button {:label "Clean"
                       :on-click fn-clean #_(reset! rf_is_output false)
                       :disabled (not @rf_is_output)
                       :icon "pi pi-times-circle"
                       :class "ms-5 btn btn-primary"}]
           ]
          [:div
           
           [:> Tag {:class "bg-transparent text-white mb-2"
                    :value @rf_dir}]
           (when (> (count @rf_file) 0)
             [:> Tag {:severity "info"
                      :class "bg-transparent text-white border"
                      :value @rf_file}])
           [:i {:class "small fw-lighter ms-2"} @rf_dt]
           ]
          [:> InputTextarea {:rows 30 :cols 50
                             :disabled false
                             :autoResize true
                             :value @rf_code}]
          ]
         [:> TabPanel {:header "History"
                       :disabled true}
          ]
         ]
        
        ]
       ]]
     (if @my-switch
       [:div
        ]
       )
     ]
    ))

(rdom/render [my-component] (.getElementById js/document "main"))

(defn ^:async init-svc-data []
  (let [b_res (await (js/fetch "/c/bb/robot.bb?q=base"))
        b_json (await (.json b_res))
        curr_key "0"
        e_res (await (js/fetch "/c/bb/robot.bb?d="))
        e_json (await (.json e_res))]
  (h_fn_base (js->clj b_json :keywordize-keys true))
  (if (= (get-in @rf_main [0 :expanded]) true) (fn_expand curr_key (js->clj e_json)))
 ))

(init-svc-data)

