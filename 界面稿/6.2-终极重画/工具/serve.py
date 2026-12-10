# 本机小服务（只听 127.0.0.1:8766）：照常给出 界面稿/6.2-终极重画/ 里的文件；另外收 POST /save/<文件名>，把内容存进 工具/收到的/（从原型页面里取东西用）
import http.server, os, sys, urllib.parse
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, '工具', '收到的')
os.makedirs(OUT, exist_ok=True)
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k): super().__init__(*a, directory=ROOT, **k)
    def _cors(self):
        self.send_header('Access-Control-Allow-Origin', '*'); self.send_header('Access-Control-Allow-Headers', '*')
    def do_OPTIONS(self): self.send_response(204); self.send_header('Access-Control-Allow-Headers', '*'); self.end_headers()
    def do_POST(self):
        name = os.path.basename(urllib.parse.unquote(self.path.split('/save/', 1)[-1]))
        if '/save/' not in self.path or not name: self.send_response(404); self.end_headers(); return
        body = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        open(os.path.join(OUT, name), 'wb').write(body)
        self.send_response(200); self.send_header('Access-Control-Allow-Headers', '*'); self.end_headers(); self.wfile.write(str(len(body)).encode())
    def end_headers(self):
        self.send_header('Cache-Control', 'no-store'); self.send_header('Access-Control-Allow-Origin', '*'); super().end_headers()
http.server.ThreadingHTTPServer(('127.0.0.1', 8766), H).serve_forever()
