#!/usr/bin/env python3
"""Evaluate full raw response bytes against the exact current DroidPy classifier."""
import base64, importlib.util, json, sys
from pathlib import Path
monitor_path=Path("DroidPy-2.0/app/src/main/assets/python/droidpy_crawler_monitor.py")
spec=importlib.util.spec_from_file_location("droidpy_crawler_monitor",monitor_path)
monitor=importlib.util.module_from_spec(spec); sys.modules[spec.name]=monitor; spec.loader.exec_module(monitor)
data=json.loads(Path("artifacts/candidates.json").read_text(encoding="utf-8"))
eval_rows={x["id"]:base64.b64decode(x["body_b64"]) for x in json.loads(Path("artifacts/eval_input.json").read_text(encoding="utf-8"))}
labels=("block","attribution_only","widget_present","negative")
matrix={actual:{predicted:0 for predicted in labels} for actual in labels}
false_positives=0
for sample in data["samples"]:
    body=eval_rows[sample["id"]]
    confidence,signals,_=monitor._assess_challenge_body(sample["headers"],body,
        host=sample["source_url"].split("/")[2],status=sample["status"])
    evidence=monitor._challenge_classification(confidence,signals)
    predicted=("block" if evidence=="actual_challenge" else
        "widget_present" if evidence=="widget_present" else
        "attribution_only" if evidence in ("vendor_attribution","integration_container") else "negative")
    expected=sample["expected_classification"]
    matrix[expected][predicted]+=1
    if expected=="negative" and predicted=="block": false_positives+=1
    detected_vendors=sorted({signal.split(":",2)[1].split(".",1)[0] for signal in signals if ":" in signal and signal.split(":",2)[1] not in ("explicit","generic")})
    print(f'{sample["id"]}: expected={expected} predicted={predicted} expected_vendor={sample.get("expected_vendor","unknown")} detected_vendors={detected_vendors} evidence={evidence} confidence={confidence}')
report={"samples":len(data["samples"]),"confusion_matrix":matrix,"false_positives":false_positives}
Path("artifacts/eval_input.json").unlink(missing_ok=True)
Path("artifacts/evaluation.json").write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding="utf-8")
print(json.dumps(report,ensure_ascii=False,indent=2))
