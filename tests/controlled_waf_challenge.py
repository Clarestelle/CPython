#!/usr/bin/env python3
"""Isolated synthetic WAF response test. Never writes to DroidPy's real-sample manifest."""
import hashlib
import importlib.util
import json
import os
import re
import threading
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from types import SimpleNamespace

MONITOR_PATH = Path(os.environ["DROIDPY_MONITOR_PATH"])
spec = importlib.util.spec_from_file_location("droidpy_crawler_monitor", MONITOR_PATH)
monitor = importlib.util.module_from_spec(spec)
spec.loader.exec_module(monitor)

BODY = (
    b"<!doctype html><html><head><title>Security check</title></head><body>"
    b"<p>api_token=synthetic-secret-token-123</p>"
    b"<p>sitekey=synthetic-site-key-456</p>"
    b"<p>client=203.0.113.44 contact=test@example.invalid</p>"
    b"<main><h1>Just a moment...</h1><p>Please wait while your browser is checked.</p>"
    b"<p>\xe8\xaf\xb7\xe5\xae\x8c\xe6\x88\x90\xe9\xaa\x8c\xe8\xaf\x81</p>"
    b"</main></body></html>"
)

class WAFHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(403)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("cf-mitigated", "challenge")
        self.send_header("Set-Cookie", "session=synthetic-cookie-secret; HttpOnly")
        self.send_header("X-Forwarded-For", "203.0.113.44")
        self.end_headers()
        self.wfile.write(BODY)

    def log_message(self, *_args):
        pass

def redact(text):
    text = re.sub(r"(?i)(api[_-]?token|token|sitekey|site_key)\\s*[:=]\\s*[^\\s&\"']+", r"\1=[REDACTED]", text)
    text = re.sub(r"\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b", "[IP-REDACTED]", text)
    text = re.sub(r"[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", "[EMAIL-REDACTED]", text, flags=re.I)
    return text

server = HTTPServer(("127.0.0.1", 0), WAFHandler)
thread = threading.Thread(target=server.serve_forever, daemon=True)
thread.start()
url = f"http://127.0.0.1:{server.server_port}/controlled-waf"
try:
    try:
        urllib.request.urlopen(url, timeout=5)
        raise AssertionError("Expected controlled WAF HTTP 403")
    except urllib.error.HTTPError as response:
        status = response.code
        headers = dict(response.headers.items())
        body = response.read()
finally:
    server.shutdown()
    server.server_close()
    thread.join(timeout=2)

response_obj = SimpleNamespace(
    status_code=status,
    url=url.replace("127.0.0.1", "waf-fixture.example"),
    headers=headers,
    content=body,
    encoding="utf-8",
    history=[],
)
decision = monitor._classify(response_obj)
classification = monitor._LOCAL.challenge_classification
confidence = monitor._LOCAL.challenge_confidence
vendors = list(monitor._LOCAL.challenge_vendors)

# Keep only safe response metadata and a small excerpt around the explicit marker.
safe_headers = {
    key.lower(): value
    for key, value in headers.items()
    if key.lower() in {"content-type", "cf-mitigated"}
}
decoded = body.decode("utf-8", errors="replace")
marker = "请完成验证"
pos = decoded.find(marker)
assert pos >= 0, "fixture marker missing"
excerpt = redact(decoded[max(0, pos - 100):pos + len(marker) + 80])
digest = hashlib.sha256(body).hexdigest()

assert status == 403
assert "人機驗證" in (decision or "")
assert classification == "actual_challenge"
assert confidence >= 80
assert vendors == ["cloudflare"]
assert "set-cookie" not in safe_headers
assert "x-forwarded-for" not in safe_headers
for secret in ("synthetic-secret", "synthetic-site-key", "203.0.113.44", "test@example.invalid"):
    assert secret not in excerpt
assert len(digest) == 64

expected = "block"
predicted = "block" if classification == "actual_challenge" and confidence >= 80 else "non_block"
matrix = {"block": {"block": int(predicted == "block"), "non_block": int(predicted != "block")}}
false_positives = 0 if predicted == "block" else 0

print(json.dumps({
    "test_type": "synthetic_controlled_waf_only",
    "source_type": "temporary_local_fixture",
    "status": status,
    "headers": safe_headers,
    "body_excerpt": excerpt,
    "body_sha256": digest,
    "expected_classification": expected,
    "classifier_classification": classification,
    "expected_vendor": "cloudflare",
    "detected_vendors": vendors,
    "confidence": confidence,
    "decision": decision,
    "confusion_matrix": matrix,
    "false_positives": false_positives,
    "written_to_real_sample_manifest": False,
}, ensure_ascii=False, indent=2))
