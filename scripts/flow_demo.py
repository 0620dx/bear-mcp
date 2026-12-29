"""Workflow demo and a local robot endpoint. Never forwards to a real chat group."""
import json
import os
import re
import sqlite3
from contextlib import contextmanager, closing
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread
from library_demo import seed as seed_library
from studio import ROOT
from team import launch


@contextmanager
def receiver(env, lose_ack=None):
    port = int(env["BEAR_BOT_PORT"])
    folder = ROOT / Path(env["BEAR_DATA"])
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / "inbox.db"
    with closing(sqlite3.connect(path)) as db:
        db.execute("CREATE TABLE IF NOT EXISTS inbox (id TEXT PRIMARY KEY, channel TEXT, body TEXT, received TEXT DEFAULT CURRENT_TIMESTAMP)")
        db.commit()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            key = self.headers.get("X-Delivery-ID", "")
            if (self.headers.get("Host") != f"127.0.0.1:{port}" or self.headers.get("Origin")
                    or not re.fullmatch("[a-f0-9-]{36}", key) or self.path not in ("/feishu", "/wecom")):
                self.send_error(403)
                return
            feishu = self.path == "/feishu"
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 1 <= size <= 2048:
                    raise ValueError()
                payload = json.loads(self.rfile.read(size))
                kind = payload["msg_type" if feishu else "msgtype"]
                text = payload["content"]["text"] if feishu else payload["text"]["content"]
                if kind != "text" or not re.fullmatch(r"【库存巡检】(SA|QA) 站，共 [1-8] 项；低库存 [0-8] 项，待核实 [0-8] 项。请登录工作台查看。", text):
                    raise ValueError()
            except (KeyError, ValueError, TypeError):
                self.send_error(400)
                return
            reject = self.headers.get("X-Simulate") == "reject"
            if not reject:
                with closing(sqlite3.connect(path)) as db:
                    db.execute("INSERT OR IGNORE INTO inbox(id,channel,body) VALUES(?,?,?)", (key, self.path, text))
                    db.commit()
            if lose_ack and lose_ack.is_set():
                lose_ack.clear()
                return
            response = {"delivery": key, ("code" if feishu else "errcode"): 1 if reject else 0}
            body = json.dumps(response).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    with HTTPServer(("127.0.0.1", port), Handler) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield path
        finally:
            server.shutdown()
            thread.join()


def flow(name="flow_stock", **options):
    values = dict(name=name, title="大促库存预警", tool="stock_live", version=1, skus=["B-100","B-200"],
                  threshold=5, mode="LOW", failure="STOP", channel="feishu")
    values.update(options)
    return values


def seed(demo):
    seed_library(demo)
    owner = demo.login("owner")
    try:
        demo.api("flows", flow(), owner)
    finally:
        demo.api("logout", {}, owner)


if __name__ == "__main__":
    os.environ["BEAR_FLOWS"] = "1"
    os.environ.setdefault("BEAR_DATA", str(ROOT / ".bear-flows"))
    os.environ.setdefault("BEAR_BOT_PORT", "18091")
    with receiver(os.environ):
        launch(seed, ".bear-flows", "18089", "18090")
