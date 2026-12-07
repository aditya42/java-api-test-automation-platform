import json, pathlib, xml.etree.ElementTree as ET
p=pathlib.Path("target")
p.mkdir(exist_ok=True)
reports=list(p.glob("surefire-reports/TEST-*.xml"))
totals={k:0 for k in ("tests","failures","errors","skipped")}
classes=set()
for f in reports:
    root=ET.parse(f).getroot()
    classes.add(root.attrib.get("name", ""))
    for k in totals: totals[k]+=int(root.attrib.get(k,0))
required={"sports.ContractTest","sports.ApiTest","sports.PatternTest"}
missing=sorted(required-classes)
go=bool(reports and totals["tests"]>=32 and not missing and not any(totals[k] for k in ("failures","errors","skipped")))
result={"decision":"GO" if go else "NO_GO","scope":"automated reference suite only",**totals,"missing_suites":missing}
(p/"qualification.json").write_text(json.dumps(result,indent=2))
print(result)
raise SystemExit(0 if go else 1)
