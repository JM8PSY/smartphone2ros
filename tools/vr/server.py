"""スマホのセンサの値を、Quest（WebXR）の数値パネルに出すためのサーバ。

    python tools/vr/server.py --listen                 # ルータが無いとき（自分で待ち受ける）
    python tools/vr/server.py --endpoint tcp/PCのIP:7447   # rmw_zenohdが動いているとき

WebXRはsecure context（HTTPS、またはlocalhost）でないと動かないので、既定では自己署名のHTTPSで配る。
QuestをUSBでつないで `adb reverse tcp:8443 tcp:8443` を張るなら、`--http` で平文にして
`http://localhost:8443` を開けば、証明書の警告なしで入れる。
"""
from __future__ import annotations

import argparse
import json
import socket
import ssl
import subprocess
import sys
import threading
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
WEB = HERE / "web"
CERT_DIR = HERE / ".cert"
CERT = CERT_DIR / "cert.pem"
KEY = CERT_DIR / "key.pem"
DEFAULT_PORT = 8443
DEFAULT_ENDPOINT = "tcp/0.0.0.0:7447"


def local_ip() -> str:
    """LANで他の機器から見えるアドレス。つながっていなければlocalhost。"""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("192.0.2.1", 1))  # TEST-NET-1。実際には送らない
            return s.getsockname()[0]
        except OSError:
            return "127.0.0.1"


def ensure_cert(host: str) -> None:
    """自己署名の証明書を作る（無ければ）。opensslを使うので、追加のPythonパッケージは要らない。"""
    if CERT.exists() and KEY.exists():
        return
    CERT_DIR.mkdir(exist_ok=True)
    print(f"自己署名の証明書を作ります（{CERT_DIR}）")
    subprocess.run(
        ["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "825",
         "-keyout", str(KEY), "-out", str(CERT), "-subj", "/CN=phone-ros2-vr",
         "-addext", f"subjectAltName=IP:{host},IP:127.0.0.1,DNS:localhost"],
        check=True, capture_output=True)


class Handler(SimpleHTTPRequestHandler):
    collector = None  # main()が入れる

    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(WEB), **kwargs)

    def do_GET(self):  # noqa: N802
        if self.path.startswith("/events"):
            self._events()
        else:
            super().do_GET()

    def _events(self) -> None:
        """Server-Sent Events。送るのは一方向だけなので、WebSocketのライブラリが要らない。"""
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "keep-alive")
        self.end_headers()
        try:
            while True:
                data = json.dumps(self.collector.snapshot(), ensure_ascii=False)
                self.wfile.write(f"data: {data}\n\n".encode())
                self.wfile.flush()
                time.sleep(0.1)  # 10Hz。数値を読むには十分で、Questの電池にもやさしい
        except (BrokenPipeError, ConnectionResetError):
            pass  # ヘッドセットが閉じただけ

    def end_headers(self):
        # ヘッドセット側に古い画面が残らないようにする
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def log_message(self, fmt, *args):
        if "/events" not in (args[0] if args else ""):
            super().log_message(fmt, *args)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    source = parser.add_mutually_exclusive_group()
    source.add_argument("--endpoint", help="つなぐZenohルータ（例 tcp/192.168.1.10:7447）")
    source.add_argument("--listen", nargs="?", const=DEFAULT_ENDPOINT, metavar="ENDPOINT",
                        help=f"ルータを立てずに自分で待ち受ける（既定 {DEFAULT_ENDPOINT}）")
    parser.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"配信するポート（既定 {DEFAULT_PORT}）")
    parser.add_argument("--http", action="store_true",
                        help="平文で配る。adb reverseでlocalhostとして開くとき用")
    args = parser.parse_args()
    if not args.endpoint and not args.listen:
        parser.error("--endpoint か --listen のどちらかを指定してください")

    # zenohはここで読む。--helpだけなら要らない
    from collector import Collector, open_session, start

    collector = Collector()
    Handler.collector = collector
    session = open_session(args.listen or args.endpoint, listen=bool(args.listen))
    subscribers = start(session, collector)

    host = local_ip()
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    scheme = "http"
    if not args.http:
        ensure_cert(host)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(CERT, KEY)
        server.socket = context.wrap_socket(server.socket, server_side=True)
        scheme = "https"

    where = f"{args.listen}（待ち受け）" if args.listen else f"{args.endpoint}（接続）"
    print(f"zenoh: {where}")
    print(f"Questのブラウザで開く: {scheme}://{host}:{args.port}/")
    if args.http:
        print(f"  （QuestをUSBでつないで `adb reverse tcp:{args.port} tcp:{args.port}` を張り、"
              f"http://localhost:{args.port}/ を開く）")
    else:
        print("  自己署名なので、初回は証明書の警告が出ます。［詳細］→［アクセスする］で進んでください")
    print("止めるには Ctrl+C")

    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("\n止めます")
    finally:
        server.shutdown()
        for subscriber in subscribers:
            subscriber.undeclare()
        session.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
