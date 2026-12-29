"""Verify tool production, migration and rollback with real loopback processes."""
import json
import os
import tempfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread
from studio import start, stop
from team import Demo
from test_release import freeport
from versions import NAME, seed


class ModelFixture(BaseHTTPRequestHandler):
    """Deterministic protocol fixture, not an LLM."""
    def do_POST(self):
        assert self.path == "/v1/chat/completions"
        req = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert set(req) == {"messages", "model", "stream"}
        idea = dict(source="/inventory/v2", name="stock_suggested", quantity="units", description="查询库存")
        if req["messages"][1]["content"] == "extra":
            idea["audience"] = "both"
        data = json.dumps(dict(choices=[dict(message=dict(content=json.dumps(idea)))])).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(data)


def run(env, children):
    for app in ("SimErp", "Studio"):
        children.append(start(app, env))
    demo = Demo(env)
    seed(demo)
    api = demo.api
    owner, lin, mei = map(demo.login, ["owner", "lin", "mei"])
    name = NAME
    args = dict(site="SA", sku="B-100")
    path = "tools/" + name

    def catalog():
        return api("catalog", session=owner)

    def track():
        return catalog()["tracks"][name]

    def move(action, status=200, **values):
        body = dict(name=name, revision=track()["revision"], action=action)
        body.update(values)
        return api("lifecycle", body, owner, status)

    def fix(retired=False, revoked=False, quantity=24):
        api("fixture", dict(quantity=quantity, retired=retired, slow=False, revoked=["lin"] if revoked else []), erp=True)

    api("lifecycle", dict(name=name, action="release"), lin, 403)
    api("catalog", session=mei, expected=403)
    assert api("assist", dict(goal="新版库存", mode="rules"), owner)["draft"]["source"] == "/inventory/v2"
    draft = api("assist", dict(goal="stock", mode="model"), owner)["draft"]
    assert draft["audience"] == "approval" and draft["name"] not in catalog()["tools"]
    api("assist", dict(goal="extra", mode="model"), owner, 502)
    move("copy", target="stock_clone")
    assert catalog()["tools"]["stock_clone"]["audience"] == "approval"
    doc = dict(openapi="3.0.3", paths={"/inventory":{"get":{"operationId":"stock_one"}},
                                       "/inventory/v2":{"get":{"operationId":"stock_two"}},
                                       "/other":{"get":{}}, "/orders":{"post":{}}})
    batch = dict(document=doc, selected=[])
    api("import", batch, mei, 403)
    assert api("import", batch, owner)["skipped"] == 2
    api("import", dict(batch, selected=["/orders"]), owner, 400)
    api("import", dict(batch, selected=["/inventory"]), owner)
    assert "stock_two" not in catalog()["tools"]
    api("import", dict(batch, selected=["/inventory/v2","/inventory"]), owner, 409)
    assert "stock_two" not in catalog()["tools"]
    doc["paths"]["/inventory"]["get"]["operationId"] = "stock_three"
    result = api("import", dict(batch, selected=["/inventory","/inventory/v2"]), owner)
    assert len(result["drafts"]) == 2
    assert [t["name"] for t in api("tools", session=lin)["tools"]] == [name]
    api("publish", dict(name="stock_two"), owner, 409)
    move("link", kind="Report", consumer="日报", owner="数据组", field="available")
    assert len(track()["uses"]) == 2
    original = catalog()["tools"][name]
    tool = {k:v for k,v in original.items() if k != "status"}
    tool.update(source="/inventory/v2", siteKey="market", fields=dict(sellable="units", asOf="as_of"))
    move("stage", 409, tool=dict(tool, audience="lin"))
    move("stage", 400, tool=dict(tool, source="/orders"))
    move("stage", 400, tool=dict(tool, fields={**tool["fields"], "internalCost":"cost"}))
    revision = track()["revision"]
    move("stage", tool=tool)
    move("release", 409)
    move("test", 409, revision=revision)
    move("sample", sku="B-200", expected=1)
    assert move("test", 409)["error"] == "SAMPLE_MISMATCH"
    move("sample", sku="B-200", expected=0)
    assert move("test")["probe"]["data"]["units"] == 0
    move("sample", sku="B-100", expected=24)
    move("release", 409)
    assert move("test")["probe"]["data"]["units"] == 24
    assert api(path, args, lin)["data"]["available"] == 24
    move("pilot", user="lin")
    trial = dict(market="SA", sku="B-100")
    assert api(path, trial, lin)["data"]["units"] == 24
    assert api(path, dict(args, site="QA"), mei)["data"]["available"] == 12
    api(path, args, lin, 400)
    fix(revoked=True)
    assert not api("tools", session=lin)["tools"]
    api(path, trial, lin, 403)
    fix()
    move("stop")
    assert api(path, args, lin)["data"]["available"] == 24
    fix(quantity=7)
    move("release", 409)
    fix()
    move("release")
    assert api(path, dict(trial, market="QA"), mei)["data"]["units"] == 12
    fix(retired=True)
    monitor = api("monitor", session=owner)
    assert monitor["retired"] and not monitor["blocked"]
    assert move("rollback", 410, version=1)["error"] == "SOURCE_RETIRED"
    assert api(path, trial, lin)["data"]["units"] == 24
    fix(revoked=True)
    move("rollback", version=1)
    api(path, args, lin, 403)
    fix()
    assert api(path, args, lin)["data"]["available"] == 24
    compatible = dict(tool, siteKey="site", fields=original["fields"])
    move("stage", tool=compatible)
    move("test")
    move("release")
    fix(retired=True)
    assert api(path, args, lin)["data"]["available"] == 24
    assert catalog()["tools"][name]["source"] == "/inventory/v2"
    print("PASS compatibility: original request and output even with old ERP retired")
    fix()
    stop(children.pop())
    children.append(start("Studio", env))
    owner = demo.login("owner")
    line = track()
    assert len(line["history"]) == 4 and len(line["uses"]) == 2 and line["sample"]["expected"] == 24
    print("PASS versions: import, model fixture, staging, sample, trial isolation, retirement, rollback, restart")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp, HTTPServer(("127.0.0.1", 0), ModelFixture) as model:
        Thread(target=model.serve_forever, daemon=True).start()
        env = dict(os.environ, BEAR_DATA=tmp, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport(),
                   BEAR_LOCAL_MODEL="fixture", BEAR_MODEL_PORT=str(model.server_port))
        children = []
        try:
            run(env, children)
        finally:
            for child in reversed(children):
                stop(child)
            model.shutdown()
