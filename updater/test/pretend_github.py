"""A pretend GitHub for the phone test, with private repositories that only "good-key" can read.

pretend_github.py <Unsigned.apk> <Signed.apk>
"""
import hashlib, json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

unsigned, signed = (open(p, "rb").read() for p in sys.argv[1:])
BLOB = hashlib.sha1(signed).hexdigest()
BASE = "http://10.0.2.2:8765"


class GitHub(BaseHTTPRequestHandler):
    def do_GET(self):
        u = urlparse(self.path)
        ref = parse_qs(u.query).get("ref", [""])[0]
        if self.headers.get("Authorization") != "Bearer good-key":
            return self.answer(401, {})
        answers = {
            "/user/repos": [{"full_name": "me/alpha", "private": True}, {"full_name": "me/notes", "private": True}],
            "/repos/me/alpha/releases": [{"tag_name": "build", "draft": False, "prerelease": False, "assets": [
                {"id": 1, "name": "app.apk", "url": f"{BASE}/repos/me/alpha/releases/assets/1", "size": len(unsigned), "updated_at": "t"}]}],
            "/repos/me/alpha/releases/assets/1": unsigned,
            "/repos/me/alpha/branches": [{"name": "main"}, {"name": "app"}],
            "/repos/me/alpha/contents": [{"type": "file", "name": "alpha.apk", "sha": BLOB, "size": len(signed)}] if ref == "app" else [],
            f"/repos/me/alpha/git/blobs/{BLOB}": signed,
            "/repos/me/notes/releases": [],
            "/repos/me/notes/branches": [{"name": "main"}],
            "/repos/me/notes/contents": [],
        }
        self.answer(200, answers[u.path]) if u.path in answers else self.answer(404, {})

    def answer(self, code, body):
        body = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("github-authentication-token-expiration", "2030-01-02 03:04:05 UTC")
        self.end_headers()
        self.wfile.write(body)


ThreadingHTTPServer(("0.0.0.0", 8765), GitHub).serve_forever()
