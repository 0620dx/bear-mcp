"""Exercise the real local ERP, the gateway and the LiveStdio draft tool."""
import argparse
import json
import os
import subprocess
import tempfile

from studio import start, stop, spawn
from team import Demo
from test_release import freeport


BUILDER = "hub_create_draft"


def build(env, ticket, payload):
    proc = spawn("LiveStdio", dict(env, BEAR_TOOL_TICKET=ticket), stdin=subprocess.PIPE,
                 stdout=subprocess.PIPE, text=True, encoding="utf-8")
    try:
        calls = [("initialize", dict(protocolVersion="2025-06-18")),
                 ("notifications/initialized", {}), ("tools/list", {}),
                 ("tools/call", dict(name=BUILDER, arguments=payload))]
        messages = [dict(jsonrpc="2.0", method=k, params=v, **({} if i == 1 else {"id": i}))
                    for i, (k, v) in enumerate(calls)]
        out, _ = proc.communicate("".join(json.dumps(m)+"\n" for m in messages), timeout=46)
        _, listing, call = [json.loads(s)["result"] for s in out.splitlines()]
        assert [t["name"] for t in listing["tools"]] == [BUILDER]
        assert not call["isError"], call
        return call["structuredContent"]
    finally:
        stop(proc)


def run(env, browser):
    demo = Demo(env)
    api = demo.api
    owner, lin, mei = map(demo.login, ("owner", "lin", "mei"))
    sources = {s["id"]: s for s in api("hub", session=owner)["sources"]}
    order = sources["orders"]
    req = dict(url=order["url"], arguments=order["inputs"], auth="bound")
    probe = "hub/probe"
    api(probe, req, lin, 403)
    api(probe, dict(req, url=demo.erp+"/fixture"), owner, 400)
    api(probe, dict(req, arguments=dict(site="QA", orderNo="SO-1001")), owner, 400)
    for s in sources.values():
        if s["kind"] != "GET":
            continue
        report = api(probe, dict(req, url=s["url"], arguments=s["inputs"]), owner)
        assert report["httpStatus"] == 200 and report["elapsedMs"] >= 0
        assert report["request"]["authorization"] == "Bearer ••••••••"
        if "/v1/" in s["url"]:
            assert report["response"]["code"] == "000000"
        print(s["id"], report["response"])
    bad = api(probe, dict(req, arguments=dict(orderNo="SO-9999")), owner, 404)
    assert bad["httpStatus"] == 404 and bad["error"] == "DOCUMENT_NOT_FOUND"
    body = dict(name="hub_orders", description="Read order", inputs={"orderNo": "ref"},
                outputs={"data.amount.currency": "currency", "data.amount.total": "total"},
                source="orders", audience="both", revision="", recording=None)
    api(probe, req, owner)
    anon = api(probe, dict(req, auth="none"), owner, 403)
    assert anon["httpStatus"] == 401 and "response" not in anon
    assert api("hub/save", body, owner, 409)["error"] == "PROBE_FIRST"
    assert api(probe, req, owner)["response"]["data"]["buyer"] == "A***"
    saved = api("hub/save", body, owner)
    ref = dict(name=saved["name"], revision=saved["revision"])
    args = {"ref": "SO-1002"}
    assert api("hub/test", dict(ref, arguments=args), owner)["data"] == dict(currency="SAR", total=89)
    api("hub/publish", ref, owner)
    tool = "tools/"+ref["name"]
    assert api(tool, args, mei)["data"] == dict(currency="QAR", total=89)
    assert api("hub", session=lin)["items"][0]["examples"] == {"orderNo": "SO-1001"}
    old = api("client", dict(only=ref["name"]), lin)["ticket"]
    assert api(tool, args, old)["data"]["currency"] == "SAR"
    api("access-demo", dict(user="lin", blocked=["orders.read"]), erp=True)
    assert not api("tools", session=old)["tools"] and not api("hub", session=lin)["items"]
    assert api(tool, args, old, 403)["error"] == "ERP_ACTION_DENIED"
    api("client", dict(only=ref["name"]), lin, 403)
    api("access-demo", dict(user="owner", blocked=["orders.read"]), erp=True)
    assert api(probe, req, owner, 403)["httpStatus"] == 403
    api("access-demo", dict(user="owner", blocked=[]), erp=True)
    print("PASS GET probes, redaction, failed probe invalidates save, ERP scope, revocation")

    issue = dict(only=BUILDER, minutes=15)
    api("client", issue, lin, 403)
    ticket = api("client", issue, owner)["ticket"]
    payload = dict(url=order["url"], name="hub_ai_order", description="Query current site order")
    path = "tools/"+BUILDER
    api(path, payload, owner, 403)
    api(path, payload, api("client", {}, owner)["ticket"], 403)
    api(path, dict(payload, url=demo.erp+"/access-demo"), ticket, 400)
    api(path, dict(payload, arguments={"orderNo": "SO-9999"}), ticket, 404)
    api(path, dict(payload, audience="both"), ticket, 400)
    result = build(env, ticket, payload)
    assert result["status"] == "DRAFT" and result["audience"] == "owner" and "response" not in result
    draft = next(t for t in api("hub", session=owner)["items"] if t["name"] == payload["name"])
    assert draft["status"] == "DRAFT" and draft["outputs"]["data.amount.total"] == "total"
    ref = dict(name=draft["name"], revision=draft["revision"])
    api("hub/publish", ref, ticket, 403)
    api("hub/publish", ref, owner, 409)
    assert api("hub/test", dict(ref, arguments=order["inputs"]), owner)["data"]["total"] == 198
    print("PASS LiveStdio builder: isolated scope, actual probe, owner draft, no auto-publish")
    if not browser:
        return
    for key, expected in [("forum", "如何避免把库存超时当成缺货？"), ("parcel", "已到达分拨中心"), ("repair", "等待补充凭证")]:
        ep = sources[key+"_page"]
        r = ep["recording"]
        url = r["startUrl"]
        steps = [dict(kind=s["kind"], url=url, target=dict(selector=s["selector"],
                 selectorType="xpath", label=s.get("label"))) for s in r["steps"]]
        row = dict(status="recorded", id=r["id"], startUrl=url, endUrl=url, steps=steps)
        assert api("hub/inspect", dict(recording=row), owner)["id"] == ep["id"]
        web = dict(body, name="hub_"+key, description=ep["title"], inputs={}, source=ep["id"],
                   recording=row, outputs={"field1": "subject", "field2": "detail"})
        saved = api("hub/save", web, owner)
        trial = api("hub/test", dict(name=saved["name"], revision=saved["revision"], arguments={}), owner)
        assert trial["data"]["subject"] == expected and trial["data"]["detail"] and trial["runId"]
        print("PASS replay", key, trial["data"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--browser", action="store_true")
    opt = parser.parse_args()
    with tempfile.TemporaryDirectory() as folder:
        env = dict(os.environ, BEAR_CONSOLE="1", BEAR_DATA=folder, BEAR_CALLS_PER_MINUTE="90",
                   BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport())
        env.pop("BEAR_HUB_SOURCES", None)
        children = []
        try:
            for app in ("SimErp", "Studio"):
                children.append(start(app, env))
            run(env, opt.browser)
        finally:
            for child in reversed(children):
                stop(child)
