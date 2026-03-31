(sp/set-resource-path! "/Users/tcc/wa/tad.tk/c/tmpl")

(prn req)

{:body (sp/render-file "home.html" nil)}
