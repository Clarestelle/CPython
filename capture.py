#!/usr/bin/env python3
"""Bounded, allowlisted raw HTTP capture. Stdlib only; never creates block evidence."""
import argparse, base64, hashlib, json, re, ssl, urllib.error, urllib.parse, urllib.request
from datetime import datetime, timezone
from pathlib import Path

ALLOWED_TYPES={"vendor_demo","own_site","own_capture"}
ALLOWED_HEADERS={"content-type","content-length","server","cf-mitigated","x-powered-by","cache-control"}
MARKERS=("cf-chl-","cf-mitigated","hcaptcha","recaptcha","g-recaptcha","cf-turnstile","turnstile","px-captcha","datadome","akamai bot manager")
EXCERPT_PATTERNS={
    "widget_present": re.compile(r"""<(?:div|input|textarea)\b[^>]*(?:h-captcha|g-recaptcha|cf-turnstile|h-captcha-response|g-recaptcha-response|cf-turnstile-response)[^>]*>""",re.I),
    "attribution_only": re.compile(r"""<script\b[^>]*\bsrc\s*=\s*(['"])[^'"]*(?:hcaptcha\.com/1/api\.js|(?:www\.)?google\.com/recaptcha/(?:api|enterprise)\.js|recaptcha\.net/recaptcha/(?:api|enterprise)\.js|challenges\.cloudflare\.com/turnstile/v0/api\.js)[^'"]*\1[^>]*>""",re.I),
    "block": re.compile(r"""cf-mitigated\s*[:=]\s*challenge""",re.I),
}
SENSITIVE=re.compile(r"(?i)(cookie|set-cookie|authorization|bearer|token|sitekey|api[_-]?key|secret|session|incident[_-]?id|support[_-]?id)(?:\s*[:=]\s*|\s+)[^\s&;,<>]+")
EMAIL=re.compile(r"(?i)\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b")
IP=re.compile(r"(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?![\w.])")
IPV6=re.compile(r"(?<![0-9A-Fa-f:])(?:[0-9A-Fa-f]{1,4}:){2,7}[0-9A-Fa-f]{0,4}(?![0-9A-Fa-f:])")
URL_QUERY=re.compile(r"""(?i)(https?://[^\s"'<>?]+)\?[^\s"'<>]*""")
PASSWORD_VALUE=re.compile(r"""(?i)(<input\b(?=[^>]*\btype\s*=\s*["']password["'])[^>]*\bvalue\s*=\s*["'])[^"']*(["'])""")
NONCE_VALUE=re.compile(r"""(?i)(\bnonce\s*=\s*["'])[^"']*(["'])""")
SECRET_VALUE=re.compile(r'''(?i)(["']?(?:token|sitekey|api[_-]?key|secret|authorization)["']?\s*[:=]\s*["']?)[^"'\s&,<>]+''')
EXPECTED_CLASSIFICATION={
    "block":"actual_challenge",
    "attribution_only":"vendor_attribution",
    "widget_present":"widget_present",
    "negative":"no_signal",
}

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise urllib.error.HTTPError(req.full_url, code, "redirect refused", headers, fp)

def clean(s):
    s=SENSITIVE.sub("[REDACTED]",s)
    s=SECRET_VALUE.sub("[REDACTED]",s)
    s=URL_QUERY.sub(r"\1",s)
    s=PASSWORD_VALUE.sub(r"\1[REDACTED]\2",s)
    s=NONCE_VALUE.sub(r"\1[REDACTED]\2",s)
    s=IPV6.sub("[IP]",s)
    return IP.sub("[IP]",EMAIL.sub("[EMAIL]",s))

def extract_excerpt(text, capture_class):
    """Select the smallest source marker matching the declared evidence class."""
    pattern=EXCERPT_PATTERNS.get(capture_class)
    match=pattern.search(text) if pattern else None
    if match:
        pos=match.start()
        return text[max(0,pos-120):min(len(text),match.end()+160)]
    low=text.lower()
    positions=[low.find(marker) for marker in MARKERS if low.find(marker)>=0]
    if positions:
        pos=min(positions)
        return text[max(0,pos-180):pos+260]
    return text[:420]

def capture(item):
    typ=item.get("source_type")
    if typ not in ALLOWED_TYPES: raise ValueError("unsupported source_type")
    capture_class=item.get("capture_class")
    p=urllib.parse.urlsplit(item.get("url",""))
    host=(p.hostname or "").lower()
    if p.scheme!="https" or not host or p.username or p.password or p.query or p.fragment:
        raise ValueError("URL must be clean HTTPS without credentials/query/fragment")
    if host not in set(item.get("allowed_hosts",[])): raise ValueError("host not explicitly allowlisted")
    if capture_class=="block": raise ValueError("block evidence must be natural own_capture; never fetched")
    if capture_class not in {"attribution_only","widget_present","negative"}:
        raise ValueError("invalid capture class")
    opener=urllib.request.build_opener(NoRedirect,urllib.request.HTTPSHandler(context=ssl.create_default_context()))
    req=urllib.request.Request(f"https://{host}{p.path or '/'}",headers={"User-Agent":"CPython-RealResponseCapture/0.1","Accept":"text/html,application/xhtml+xml,*/*;q=0.5"})
    try:
        with opener.open(req,timeout=12) as r:
            status=r.status; headers=r.headers; body=r.read(2*1024*1024+1)
    except urllib.error.HTTPError as e:
        status=e.code; headers=e.headers; body=e.read(2*1024*1024+1)
    if len(body)>2*1024*1024: raise ValueError("response exceeds 2 MiB safety limit")
    text=body.decode(headers.get_content_charset() or "utf-8",errors="replace")
    excerpt=extract_excerpt(text,capture_class)
    safe_headers={k.lower():clean(str(headers.get(k)))[:300] for k in ALLOWED_HEADERS if headers.get(k) is not None}
    return {
      "id":item["id"],"source_type":typ,"source_url":f"https://{host}{p.path or '/'}",
      "capture_class":capture_class,"expected_classification":EXPECTED_CLASSIFICATION[capture_class],
      "expected_vendor":item.get("expected_vendor","unknown"),"expected_handoff":False,
      "status":int(status),"headers":safe_headers,"body_excerpt":clean(excerpt),
      "body_sha256":hashlib.sha256(body).hexdigest(),
      "captured_at":datetime.now(timezone.utc).isoformat(),
      "_evaluation_body_b64":base64.b64encode(body).decode("ascii")
    }

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("sources",type=Path); ap.add_argument("--out",type=Path,default=Path("artifacts/candidates.json"))
    a=ap.parse_args(); config=json.loads(a.sources.read_text(encoding="utf-8"))
    samples=[capture(x) for x in config["sources"]]
    eval_rows=[{"id":x["id"],"body_b64":x.pop("_evaluation_body_b64")} for x in samples]
    Path("artifacts").mkdir(parents=True,exist_ok=True)
    Path("artifacts/eval_input.json").write_text(json.dumps(eval_rows),encoding="utf-8")
    a.out.parent.mkdir(parents=True,exist_ok=True)
    a.out.write_text(json.dumps({"schema_version":1,"samples":samples},ensure_ascii=False,indent=2),encoding="utf-8")
    print(f"captured={len(samples)}; no block samples generated; artifact={a.out}")
if __name__=="__main__": main()
