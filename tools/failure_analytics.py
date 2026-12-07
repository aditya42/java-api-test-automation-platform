import json, pathlib, xml.etree.ElementTree as ET
p=pathlib.Path("target")
p.mkdir(parents=True,exist_ok=True)
history=p/"history.json"
runs=json.loads(history.read_text()) if history.exists() else []
current={}
for f in (p/"surefire-reports").glob("TEST-*.xml"):
    for t in ET.parse(f).getroot().iter("testcase"):
        key=t.get("classname","")+"."+t.get("name","")
        failure=t.find("failure")
        if failure is None: failure=t.find("error")
        if t.find("skipped") is not None: continue
        message="" if failure is None else (failure.get("message","")+" "+(failure.text or ""))[:2000]
        category="PASS" if failure is None else ("DEPENDENCY_OR_NETWORK" if any(s in message.lower() for s in ("timeout","connection refused","503")) else "ASSERTION_OR_CODE")
        current[key]={"passed":failure is None,"category":category}
if current: runs.append(current)
runs=runs[-20:]
history.write_text(json.dumps(runs,indent=2))
keys=set().union(*(r.keys() for r in runs))
mixed=[k for k in sorted(keys) if len({r[k]["passed"] for r in runs if k in r})>1]
(p/"failure-analytics.json").write_text(json.dumps({"runs":len(runs),"suspected_flaky_or_changed":mixed,"current":current},indent=2))
