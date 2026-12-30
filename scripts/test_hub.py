"""Disposable hub acceptance. Add --browser to require a real Browser-Agent replay."""
import argparse
import copy
import json
import os
import subprocess
import tempfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread
from studio import ROOT, start, stop, spawn
from team import Demo
from test_release import freeport


class Orders(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path != "/order?site=SA&ref=X-100" or self.headers.get("Authorization"):
            self.send_error(400)
            return
        self.send_response(200)
        self.end_headers()
        self.wfile.write(b'{"site":"SA","order":{"units":0,"internal":"private"}}')


def run(env, procs, browser):
    for entry in ("SimErp", "Studio"):
        procs.append(start(entry, env))
    demo = Demo(env)
    api = demo.api
    owner, lin, mei = map(demo.login, ("owner", "lin", "mei"))

    def save(body):
        if not body["recording"]:
            ep = next(x for x in api("hub", session=owner)["sources"] if x["id"] == body["source"])
            result = api("hub/probe", dict(url=ep["url"], arguments=ep["inputs"], auth="bound"), owner)
            assert result["ok"] and result["httpStatus"] == 200
        w = api("hub/save", body, owner)
        return dict(name=w["name"], revision=w["revision"])

    def names(session):
        return [t["name"] for t in api("tools", session=session)["tools"]]

    def sdk(session, name, args):
        ticket = api("client", dict(only=name), session)["ticket"]
        proc = spawn("LiveStdio", dict(env, BEAR_TOOL_TICKET=ticket), stdin=subprocess.PIPE,
                     stdout=subprocess.PIPE, text=True, encoding="utf-8")
        try:
            calls = [("initialize", dict(protocolVersion="2025-06-18")),
                     ("notifications/initialized", {}), ("tools/list", {}),
                     ("tools/call", dict(name=name, arguments=args))]
            messages = [dict(jsonrpc="2.0", method=k, params=v, **({} if i == 1 else {"id":i}))
                        for i, (k, v) in enumerate(calls)]
            output, _ = proc.communicate("".join(json.dumps(msg)+"\n" for msg in messages), timeout=46)
            init, listing, call = [json.loads(s)["result"] for s in output.splitlines()]
            assert init["protocolVersion"] == "2025-06-18"
            assert [t["name"] for t in listing["tools"]] == [name]
            assert not call["isError"], call
            return call["structuredContent"]
        finally:
            stop(proc)

    body = dict(name="hub_item", description="Product title", inputs={"sku":"code"},
                outputs={"product.title":"title"}, source="products", audience="lin", revision="", recording=None)
    api("hub/save", body, lin, 403)
    api("hub/save", dict(body, source="http://127.0.0.1:12345/"), owner, 409)
    api("hub/save", dict(body, outputs={"internalCost":"cost"}), owner, 400)
    api("hub/save", body, owner, 409)
    ref = save(body)
    api("hub/publish", ref, owner, 409)
    args = {"code":"B-100"}
    valid = dict(ref, arguments=args)
    assert api("hub/test", valid, owner)["data"] == {"title":"棉质短袖"}
    api("hub/test", dict(ref, arguments={"code":"UNKNOWN"}), owner, 404)
    api("hub/publish", ref, owner, 409)
    new = save(dict(body, revision=ref["revision"]))
    api("hub/test", valid, owner, 409)
    api("hub/test", dict(new, arguments=args), owner)
    assert names(lin) == []
    api("hub/publish", new, owner)
    assert names(lin) == ["hub_item"] and not names(mei)
    api("tools/hub_item", dict(args, site="QA"), lin, 400)
    api("tools/hub_item", args, mei, 403)
    assert sdk(lin, "hub_item", args)["data"] == {"title":"棉质短袖"}
    ticket = api("client", dict(only="hub_item"), lin)["ticket"]
    api("hub", session=ticket, expected=403)

    failed = api("hub/probe", dict(url=json.loads(Path(env["BEAR_HUB_SOURCES"]).read_text())[0]["url"],
                                    arguments={"ref":"X-404"}, auth="bound"), owner, 502)
    assert failed["httpStatus"] == 400 and "response" not in failed
    order = save(dict(body, name="hub_order", source="local_order", inputs={"ref":"code"},
                      outputs={"order.units":"units"}))
    assert api("hub/test", dict(order, arguments={"code":"X-100"}), owner)["data"] == {"units":0}
    api("hub/publish", order, owner)
    api("tools/hub_order", {"code":"X-100"}, ticket, 403)
    api("hub/disable", new, owner)
    api("tools/hub_item", args, ticket, 401)

    raw = json.loads((ROOT / "docs/browser-agent/recorded.json").read_bytes())
    web = dict(body, name="hub_web", description="Read SA", source="stock_page",
               inputs={}, outputs={"field1":"available"}, recording=raw, audience="both")
    for patch in [dict(driver="webview2"), dict(interrupted=True), dict(replaySafety="unsafe_do_not_replay")]:
        api("hub/save", dict(web, recording=dict(raw, **patch)), owner, 400)
    other = copy.deepcopy(raw)
    other["steps"][0]["target"]["selector"] = "#other"
    api("hub/save", dict(web, recording=other), owner, 400)
    assert api("hub/inspect", dict(recording=raw), owner)["id"] == "stock_page"
    ref = save(web)
    assert "startSnapshot" not in (Path(env["BEAR_DATA"])/"hub.json").read_text(encoding="utf8")
    if browser:
        trial = api("hub/test", dict(ref, arguments={}), owner)
        assert trial["data"] == {"available":"24"}
        api("hub/publish", ref, owner)
        assert "hub_web" not in names(mei)
        api("fixture", dict(quantity=7, revoked=[], slow=False), erp=True)
        result = sdk(lin, "hub_web", {})
        assert result["data"] == {"available":"7"} and result["runId"] != trial["runId"]
        audit = api("audit/"+result["traceId"], session=owner)
        assert audit["runId"] == result["runId"] and audit["workflowId"] == raw["id"]
        print("PASS actual Browser-Agent preview 24 -> MCP 7, correlated audit")
    else:
        api("hub/test", dict(ref, arguments={}), owner, 503)
        api("hub/publish", ref, owner, 409)
    stop(procs.pop())
    procs.append(start("Studio", env))
    lin = demo.login("lin")
    assert "hub_order" in names(lin)
    if browser:
        assert "hub_web" in names(lin)
    api("fixture", dict(quantity=7, revoked=["lin"], slow=False), erp=True)
    assert not names(lin)
    api("tools/hub_order", {"code":"X-100"}, lin, 403)
    if browser:
        api("tools/hub_web", {}, lin, 403)
    print("PASS registration, mapping, stale revision, failed trial, scoped ticket, MCP, restart, revocation")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--browser", action="store_true")
    browser = parser.parse_args().browser
    with tempfile.TemporaryDirectory() as folder, HTTPServer(("127.0.0.1",0), Orders) as server:
        Thread(target=server.serve_forever, daemon=True).start()
        source = Path(folder)/"registered.json"
        source.write_text(json.dumps([dict(id="local_order", title="Orders", site="SA",
                                    url=f"http://127.0.0.1:{server.server_port}/order",
                                    inputs={"ref":"X-100"}, paths=["order.units"])]), encoding="utf8")
        env = dict(os.environ, BEAR_CONSOLE="1", BEAR_DATA=folder, BEAR_HUB_SOURCES=str(source),
                   BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport())
        if not browser:
            env["BEAR_BROWSER_AGENT_HOME"] = str(Path(folder)/"missing")
        children = []
        try:
            run(env, children, browser)
        finally:
            for child in reversed(children):
                stop(child)
            server.shutdown()
