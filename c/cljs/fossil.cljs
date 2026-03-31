(require '[reagent.core :as r]
         '[reagent.dom :as rdom]
         '[re-frame.core :as rf]
         '[clojure.walk :refer [keywordize-keys]]
         '[ajax.core :refer [GET POST] :as ajax])

(def Button js/primereact.Button)
(def Avatar js/primereact.Avatar)
(def Badge js/primereact.Badge)
(def Tag js/primereact.Tag)

(def SelectButton js/primereact.SelectButton)

(def Accordion js/primereact.Accordion)
(def AccordionTab js/primereact.AccordionTab)

(def Inplace js/primereact.Inplace)
(def InplaceDisplay js/primereact.InplaceDisplay)
(def InplaceContent js/primereact.InplaceContent)

(def DeferredContent js/primereact.DeferredContent)

(def MegaMenu js/primereact.MegaMenu)
(def Dialog js/primereact.Dialog)

(def Toast js/primereact.Toast)
(def toast-ref (atom nil))

(def Panel js/primereact.Panel)

(def DataTable js/primereact.DataTable)
(def Column js/primereact.Column)
(def Tag js/primereact.Tag)

(defonce options (atom ["Off", "On"]))
(defonce fossil_url (atom nil))
(defonce fossil_ver (atom nil))
(defonce repos (r/atom {}))

(def rr (r/atom {}))
(def repos_list (r/atom {}))

;; init repos dataset for testing
(swap! repos assoc "foo"
       {:projectName "Foo"
        :projectDescription " ... test ...."
        :repositorySize 123456
        :checkinCount 111
        :fileCount 222
        :wikiPageCount 333
        :ticketCount 444
        :ageDays 555
        :sqliteVersion "2025-12-11 23:24:05 [01409738af] (3.52.0)"})

(rf/reg-event-fx ::switch
                 (fn [{:keys [db]} _]
                   {:db (update db :switch (fnil not true)) }))
(rf/reg-event-fx ::turn-on
                 (fn [{:keys [db]} _] {:db (assoc db :switch true) }))
(rf/reg-event-fx ::turn-off
                 (fn [{:keys [db]} _] {:db (assoc db :switch false) }))
(rf/reg-sub ::my-switch (fn [db] (:switch db)))

(defn fn_error_hnd [res]
  (let [{:keys [status status-text failure]} res
        el @toast-ref]
    (when failure 
      (if-not el
        (js/alert (str "ERR: " res))
        (.show el (clj->js {:severity "error" :detail (str res)}))))
   ))

(defn h_fn_basic [response]
  (let [{:keys [running fossil-url fossil-version repos-list failure]} response]
    ;;(prn response)
    ;;(prn ">>>" (js->clj (clj->js response) :keywordize-keys true))
    ;;(prn (js->clj (js/JSON.parse response) :keywordize-keys true))
    ;;(js/alert running)
    (reset! fossil_url fossil-url)
    (reset! fossil_ver fossil-version)
    (reset! repos_list repos-list)
    (when failure (fn_error_hnd response))
    (if running
      (do (println "f-on") (rf/dispatch [::turn-on]))
      (do (println "f-off") (rf/dispatch [::turn-off]))
      )
    ))

(defn h_fn_stat [repo response]
  (println @repos)
  (println "h_fn_stat 1..1")
  (println response)
  (swap! rr update-in [repo :cnt] (fnil inc 0))
  (println "rr:: " @rr)
  (swap! repos assoc repo response)
  (println "h_fn_stat 1..2")
  (println @repos)
  )

;; init fossil running status 
;;(rf/dispatch [::turn-off])
(defn refresh-repos []
  (ajax/GET "/c/bb/fossil.bb?q=1"
            {:handler h_fn_basic :response-format :json :keywords? true}))

(refresh-repos)

(defn fn-switch [e]
  (let [_ (println "fn-switch::" e)
        res_w (ajax/GET "/c/bb/fossil.bb"
                      {:handler h_fn_basic
                       :error-handler h_fn_basic
                       :response-format :json
                       :keywords? true})
        _ (println "fn-switch..end")]
    ;;(println "123 ... " res)
    )
  )

(defn fn-onload [repo]
  (let [_ (swap! repos dissoc repo)
        _ (println "onload repo::" repo)
        res_w (ajax/GET (str "/c/bb/fossil.bb?q=stat&r=" repo)
                        {:handler (partial h_fn_stat repo)
                         :error-handler fn_error_hnd
                         :response-format :json
                         :keywords? true})]
    ;;(println (str "onload ...." repo))
    )
  )

(defn fn-onload-content [repo]
  (println (str "onload content ...." repo))
  [:i (str "onload content ...." repo)]
  )

;; 2025-12-16 assisted by copilot ===================================
(defn format-with-commas
  "Formats an integer or BigDecimal into a string with commas every 3 digits._"
  [n]
  (let [s (str n)
        groups (partition-all 3 s)
        with-commas (clojure.string/join "," (map #(apply str %) groups))]
    with-commas))

(declare differ-form-show)
(declare act-differ-repo)

(defn fn-repo-detail [repo]
  (let [val (get @repos repo)
        _ (println "repos::" @repos)
        _ (println "val::" val)
        {:keys [projectName projectDescription
                checkinCount wikiPageCount ticketCount
                ageDays fileCount repositorySize sqliteVersion]} val
        _ (println "xxx")]
    (if (nil? val)
      [:h4 " .... n/a ..."]
      [:div {:class "card col-12 px-5 bg-gradient"}
       [:div {:class "row"}
        [:div {:class "col-3 d-flex flex-column"}
         [:> Avatar {:class "flex-grow-1 w-100 fst-italic fw-bolder bg-gradient"
                     :label projectName
                     :size "xlarge"
                     :sharp "circle"}]
         [:div {:class "w-100 text-center fw-lighter"}
          [:span {:class "text-nowrap"}
           [:i {:class "pi pi-clock p-1"}]
           [:span {:class "fontx-semibold"} ageDays][:i "d"]]
          [:span {:class "text-nowrap"}
           [:i {:class "pi pi-database p-1"}]
           [:span {:class "fontx-semibold"}
            (format-with-commas repositorySize)][:i "b"]
           [:i {:class "d-none"} (get-in @rr [repo :cnt])]]
          
          ]
         ]
        [:div {:class "col-9"}
         [:h4 {:class "card-title"} (str projectDescription)]
         [:i {:class "small fw-lighter"} (str "SQLite: " sqliteVersion)]
         [:div
          [:> Button {:label "Timeline" :icon "pi pi-code"}
           [:> Badge {:value checkinCount}]]
          [:> Button {:label "Wiki" :icon "pi pi-book"}
           [:> Badge {:value wikiPageCount}]]
          [:> Button {:label "Issue" :icon "pi pi-list"}
           [:> Badge {:value ticketCount}]]                  
          [:> Button {:label "File" :icon "pi pi-file" :severity "info"
                      :on-click #(do
                                   (differ-form-show repo)
                                   (act-differ-repo repo))}
           [:> Badge {:value fileCount}]]                  
          ]
         ]
        ]])))

(defn fn-repos []
  (let [repos ["foo" "src" "web"]]
    ;;(r/as-element
    (map-indexed
     (fn [idx itm]
       (println "itm::" itm)
       [:> AccordionTab {:header (str itm ".fossil")}
        (fn-repo-detail itm)
        ])
     repos);;)
    ))

(defn fn-head-tmpl [itm opts]
  (let [opts (js->clj opts :keywordize-keys true)]
    (r/as-element
     [:div {:className (str (-> opts :className)
                            " justify-content-space-between")}
      [:div {:className "flex align-items-center gap-2"}
       [:> Button {:class "btn btn-primary"
                   :icon "pi pi-clone"
                   :on-click #(when @fossil_url
                                (.open
                                 js/window
                                 (str @fossil_url "/" itm)
                                 "_blank"))
                   :style {:font-size "0.6rem"}}]
       [:i {:class "pi pi-database"} (str " " itm ".fossil")]
       ]
      (r/create-element "div" nil (-> opts :togglerElement clj->js))
      ])))

(defn fn-panel []
  (let [repos ["foo" "src" "web"]]
    ;;(r/as-element
    (map-indexed
     (fn [idx itm]
       (println "itm::" itm)
       [:> Panel {;;:header (str itm ".fossil")
                  :toggleable true
                  :collapsed (if (not= idx -1) false true)
                  :on-expand (partial fn-onload itm)
                  :headerTemplate (partial fn-head-tmpl itm)}
        (fn-repo-detail itm)
        ])
     @repos_list);;)
    ))

;; === [bgn:differ] ===
(def diffs (r/atom []))

(defn str-js->clj
  [json-str]
  (try
    (-> (js/JSON.parse json-str)
        (js->clj :keywordize-keys true))
    (catch :default e
      (println "Invalid JSON:" (.-message e))
      nil)))

(defn open-tab-handler [res]
  (let [;;ret (-> res :response str-js->clj)
        ret res
        res (if ret res (str-js->clj res))
        ret (if ret ret res)
        el @toast-ref]
    (println "differ ret:" ret)
    (.open js/window ret "_blank")
    ;;(if (and (:severity ret) el)
    ;;  (.show el (clj->js ret)))
    )
  )

(defn uni-handler [res]
  (let [;;ret (-> res :response str-js->clj)
        ret (-> res :response keywordize-keys)
        _ (println ret)
        res (if ret res (str-js->clj res))
        ret (if ret ret res)
        el @toast-ref]
    (println "ret:" ret)
    (if (and (:severity ret) el)
      (do
        (.show el (clj->js ret))
        (when (= (:severity ret) "success")
          (println "success!")
          ;;(fn-close)
          ;;(refresh-repos)
          )))
    ))

(defn set-disabled-commit [st]
  (let [form_key ["cmt-comment" "cmt-button"]
        fn_cmnp (fn [cmnp_id]
                  (.getElementById js/document cmnp_id))
        c1st_st (-> form_key first fn_cmnp .-disabled)
        st (if (nil? st) (not c1st_st) st)
        ]
    (doall (map #(set! (.-disabled (fn_cmnp %)) st) form_key))
    (if-not st
      (-> form_key first fn_cmnp .focus)
      (set! (-> form_key first fn_cmnp .-value) ""))
    ))

(defn differ-handler [res]
  (let [;;_ (println "res::" res)
        ;;ret (-> res :response str-js->clj)
        ret res
        res (if ret res (str-js->clj res))
        ret (if ret ret res)
        el @toast-ref]
    (println "differ ret:" ret)
    (set-disabled-commit (not (and (vector? ret) (> (count ret) 0))))
    (reset! diffs ret)
    ;;(if (and (:severity ret) el)
    ;;  (.show el (clj->js ret)))
    )
  )

(defn act-differ-repo [repo]
  (let [;;repo "qux"
        params {:act "differ-repo" :repo repo}]
    (println "params:" params)
    (ajax/POST "/c/bb/fossil.bb" {:params params
                                  :format :json
                                  :keywords? true
                                  :handler differ-handler
                                  :error-handler #(do 
                                                    (uni-handler %)
                                                    (fn_error_hnd %))})
    ))

(defn act-commit-repo [repo]
  (let [;;repo "qux"
        cmnt-txt (-> (.getElementById js/document "cmt-comment") .-value)
        _ (println "cmnt:" cmnt-txt)
        params {:act "commit-repo" :repo repo :cmnt cmnt-txt}]
    (println "params:" params)
    (ajax/POST "/c/bb/fossil.bb" {:params params
                                  :format :json
                                  :keywords? true
                                  :handler #(do
                                              (uni-handler %)
                                              (act-differ-repo repo))
                                  :error-handler #(do 
                                                    (uni-handler %)
                                                    (fn_error_hnd %))})
    ))

(defn act-diff-file [repo itm]
  (let [;;repo "qux"
        params {:act "diff-file" :file-name (:name itm) :repo repo}]
    (println "params:" params)
    (ajax/POST "/c/bb/fossil.bb" {:params params
                                  :format :json
                                  :keywords? true
                                  :handler open-tab-handler
                                  :error-handler #(do 
                                                    (uni-handler %)
                                                    (fn_error_hnd %))})
    ))

(defn statusTmpl [item]
  (let [itm (js->clj item :keywordize-keys true)]
    (if (nil? itm)
      nil
      (let [svr (if (= (:status itm) "EXTRA") "error" "info")]
        (r/as-element [:> Tag {:value (:status itm) :severity svr}])))))

(defn fileTmpl [repo item]
  (let [itm (js->clj item :keywordize-keys true)]
    (when (and itm (= (:status itm) "EDITED"))
      (let []
        (r/as-element [:a {:class "pi pi-external-link"
                           :style {:text-decoration "none"}
                           :on-click #(act-diff-file repo itm)}]
                      )))))

(defn differ-form-close []
  (prn "differ-close")
  (rdom/render nil (.getElementById js/document "mega-div")))

(defn differ-form-show [repo]
  (let [cmpn
        (fn []
          [:> Dialog {:header "Differ Repo"
                      :visible true
                      :style {:width "50vw"}
                      :on-hide differ-form-close}
           [:div
            [:> DataTable {:value @diffs :size "small"}
             [:> Column {:field "status" :header "Status"
                         :body statusTmpl :style {:width "50px"}}]
             [:> Column {:field "name" :header "Name"}]
             [:> Column {;;:style {:flex "0 0 4rem"}
                         :style {:width "50px"}
                         :body (partial fileTmpl repo)}]
             ]
            ]
           [:div
            [:div {:class "mb-3 mt-3" }
             [:label {:class "form-label"} "Comment"]
             [:input {:id "cmt-comment" :class "form-control"}]]
            [:> Button {:icon "pi pi-refresh"
                        :class "btn btn-light p-button-raisedx p-button-roundedx"
                        :on-click (partial act-differ-repo repo)
                        ;; (partial set-disabled-commit nil)
                      }]
            [:button {:id "cmt-button"
                      :on-click (partial act-commit-repo repo)
                      :class "btn btn-primary ms-2"
                      :type "submit"} "Commit"]
            [:button {:on-click differ-form-close
                      :class "btn btn-primary ms-2"} "Cancel"]
            
            ]
           ])]
    (prn "differ-show")
    (rdom/render [cmpn] (.getElementById js/document "mega-div"))
    ))
;; === [end:differ] ===

;; === [bgn:MegaMenu] ===
(declare repo-form-close)

(defn act-new-repo []
  (let [form2map {"repo-name" :repo "full-path" :src "repo-user" :user}
        form_key (keys form2map)
        params (reduce
                (fn [m k]
                  (assoc m
                         (get form2map k)
                         (->> k
                              (.getElementById js/document)
                              .-value
                              )))
                {} form_key)
        params (if params (merge params {:act "add-new-repo"}))
        form_data (js/FormData.)
        _ (map (fn [[k v]] (.append form_data k v)) params)]
    (println "params:" params)
    (println "form_data:" form_data)
    (ajax/POST "/c/bb/fossil.bb" {:params params
                                  :format :json
                                  :keywords? true
                                  :handler #(do
                                              (uni-handler %)
                                              (repo-form-close)
                                              (refresh-repos))
                                  :error-handler #(do 
                                                    (uni-handler %)
                                                    (fn_error_hnd %))})
    ))

(defn repo-form-close []
  (prn "rf-close")
  (rdom/render nil (.getElementById js/document "mega-div")))

(defn repo-form-show []
  (let [cmpn
        (fn []
          [:> Dialog {:header "New Repo"
                      :visible true;;@nr_visible
                      :style {:width "50vw"}
                      :on-hide repo-form-close}
           [:div
            [:div {:class "mb-3 mt-3" }
             [:label {:class "form-label"} "1. Repo Name*"]
             [:input {:id "repo-name" :class "form-control"}]]
            [:div {:class "mb-3" }
             [:label {:class "form-label"} "2. Source Path*"]
             [:input {:id "full-path" :class "form-control"}]]
            [:div {:class "mb-3" }
             [:label {:class "form-label"} "3. User"]
             [:input {:id "repo-user" :class "form-control"}]]
            [:button {:on-click act-new-repo
                      :class "btn btn-primary"
                      :type "submit"} "Submit"]
            [:button {:on-click repo-form-close
                      :class "btn btn-primary ms-2"} "Cancel"]
            
            ]
           ])]
    (prn "rf-show")
    (rdom/render [cmpn] (.getElementById js/document "mega-div"))
    ))

(def mm_items
  (atom [{:label "Menu" :class "pi pi-box"
          :items [
                  [{:label "Fossil links"
                    :items [{:label "Repolist"
                             :command #(.open js/window
                                              (if @fossil_url @fossil_url "http://127.0.0.1:8081")
                                              "_blank")}]}]
                  [{:label "Quick actions"
                    :items [{:label "New Repo for a dir."
                             :command repo-form-show
                             ;;:command #(reset! nr_visible true)
                             }
                            #_{:label "Test form params"
                             :command act-new-repo}]}]
                  ]}]))
;; === [end:MegaMenu] ===

(defn my-component []
  (let [my-switch (rf/subscribe [::my-switch])]
    [:div
     [:h2 "Fossil SCM"]
     ;;[:p "Clicks: " (str @my-switch)]
     ;;[:p [:> Button {:on-click #(rf/dispatch [::switch])}
     ;;      "Click me!"]]
     ;;[:p [:> Button {:on-click #(rf/dispatch [::turn-on])}
     ;;      "On"]]
     ;;[:p [:> Button {:on-click #(rf/dispatch [::turn-off])}
     ;;      "Off"]]
     [:p
      [:> Toast {:ref #(reset! toast-ref %)}]
      [:> SelectButton {:value (if @my-switch "On" "Off")
                        :on-change fn-switch
                        :options @options
                        :tooltip "fossil server on/off"
                        :tooltipOptions {:position "left"}}]
      ]
     (if @my-switch
       [:div
        
        (comment [:> Button {:class "btn btn-primary"
                    :style {:font-size "0.8rem"}
                    :icon "pi pi-clone"
                    :on-click #(.open js/window @fossil_url "_blank")
                             :label "Open fossil web"}])
        [:div {:class "card"}
         [:> MegaMenu {:model @mm_items :breakpoint "960px"
                       :classx "p-3 surface-0 shadow-2"}]]
        [:div {:id "mega-div"}]
        [:hr]
        ;;[:> Accordion {:activeIndex -1} (fn-repos)]
        (fn-panel)
        (if-not (nil? @fossil_ver)
          [:i {:class "small float-end fw-lighter"} @fossil_ver])
        ]
       )
     ]))

(rdom/render [my-component] (.getElementById js/document "main"))
