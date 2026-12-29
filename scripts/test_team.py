"""Two operators, one owner and one long-lived MCP process on isolated loopback ports."""
import json
import os
import subprocess as sp
import tempfile
from pathlib import Path
from threading import Timer
from team import Demo
from studio import start, stop, spawn
from test_release import freeport


def run(folder, children):
    env = dict(os.environ, BEAR_DATA=folder, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport(),
               BEAR_CALLS_PER_MINUTE="30")
    for app in ("SimErp", "Studio"):
        children.append(start(app, env))
    demo = Demo(env)
    demo.seed()
    api = demo.api
    admin, lin, mei = map(demo.login, ("owner", "lin", "mei"))
    name = "stock_review"
    path = "tools/" + name
    args = dict(site="SA", sku="B-100")
    request = dict(tool=name, minutes=60, reason="临时盘点")
    scope = dict(only=name, minutes=60)

    def access(session):
        return api("access", session=session)

    def tools(session):
        return sorted(t["name"] for t in api("tools", session=session)["tools"])

    assert not tools(lin) and not tools(mei)
    api("monitor", session=lin, expected=403)
    api("role", dict(user="lin", role="warehouse"), lin, 403)
    api(path, args, lin, 403)
    api("client", scope, lin, 403)
    api("request", dict(request, minutes=481), lin, 400)
    api("request", request, lin)
    api("request", request, lin, 409)
    assert not tools(lin) and not access(lin)["requestable"]
    assert not access(mei)["applications"] and not access(mei)["changes"]
    approval = dict(id=access(admin)["applications"][0]["id"], action="APPROVED", minutes=15, note="单次盘点")
    api("decide", approval, lin, 403)
    api("decide", dict(approval, minutes=61), admin, 400)
    api("decide", approval, admin)
    api("decide", approval, admin, 409)
    assert tools(lin) == [name] and not tools(mei)
    assert api(path, args, lin)["data"]["available"] == 24
    api(path, dict(args, site="QA"), lin, 403)
    api("request", request, mei)
    denied = dict(approval, id=access(mei)["applications"][0]["id"], action="REJECTED")
    api("decide", denied, admin)
    assert not tools(mei)
    issued = api("client", scope, lin)
    ticket = issued["ticket"]
    assert issued["until"] == access(lin)["applications"][0]["until"]
    api("revoke-client", dict(id=issued["id"]), mei, 404)
    api("access", session=ticket, expected=403)
    mcp = spawn("LiveStdio", dict(env, BEAR_TOOL_TICKET=ticket), stdin=sp.PIPE, stdout=sp.PIPE,
                text=True, encoding="utf8")
    children.append(mcp)
    timer = Timer(40, mcp.kill)
    timer.daemon = True
    timer.start()
    ids = iter(range(1, 50))

    def rpc(method, **params):
        req = dict(jsonrpc="2.0", method=method, params=params)
        if not method.startswith("notifications/"):
            req["id"] = next(ids)
        mcp.stdin.write(json.dumps(req)+"\n")
        mcp.stdin.flush()
        if "id" in req:
            res = json.loads(mcp.stdout.readline())
            assert res["id"] == req["id"]
            print("MCP", method, res["result"].get("isError", "ok"))
            return res["result"]

    rpc("initialize", protocolVersion="2025-06-18", clientInfo=dict(name="team", version="1"), capabilities={})
    rpc("notifications/initialized")
    assert [t["name"] for t in rpc("tools/list")["tools"]] == [name]
    assert rpc("tools/call", name=name, arguments=args)["structuredContent"]["data"]["available"] == 24
    print("SA/B-100 HTTP = MCP = 24")
    api("fixture", dict(quantity=24, revoked=["lin"], slow=False), erp=True)
    assert not tools(lin) and not access(lin)["requestable"]
    assert api(path, args, lin, 403)["error"] == "ERP_REVOKED"
    api("fixture", dict(quantity=24, revoked=[], slow=False), erp=True)
    api("decide", dict(approval, action="REVOKED", note="已完成"), admin)
    assert not tools(lin)
    api(path, args, lin, 403)
    api(path, args, ticket, 401)
    result = rpc("tools/call", name=name, arguments=args)
    assert result["isError"] and result["structuredContent"]["error"] == "LOGIN_REQUIRED"
    timer.cancel()
    stop(children.pop())
    api("role", dict(user="mei", role="warehouse"), admin)
    assert tools(mei) == ["stock_warehouse"]
    assert api("tools/stock_warehouse", dict(args, site="QA"), mei)["data"]["available"] == 12
    issued2 = api("client", dict(only="stock_warehouse"), mei)
    api("revoke-client", dict(id=issued2["id"]), admin)
    api("tools", session=issued2["ticket"], expected=401)
    issued3 = api("client", dict(only="stock_warehouse"), mei)
    api("role", dict(user="mei", role="operator"), admin)
    api("tools", session=issued3["ticket"], expected=401)
    assert not tools(mei)
    api("request", request, lin)
    api("disable", dict(name=name), admin)
    assert access(lin)["applications"][0]["state"] == "RETIRED"
    assert not access(lin)["requestable"]
    status = api("monitor", session=admin)
    assert status["counts"]["denied"] >= 4 and status["network"] == "OK"
    assert status["tools"] == ["stock_warehouse"]
    events = {e["action"] for e in access(admin)["changes"]}
    assert {"ROLE","APPROVED","CLIENT_CREATE","CLIENT_REVOKE","REJECTED","REVOKED","OFF"} <= events
    saved = Path(folder, "catalog.json").read_text(encoding="utf8")
    assert all(secret not in saved for secret in (admin, lin, mei, ticket, issued2["ticket"]))
    stop(children.pop())
    children.append(start("Studio", dict(env, BEAR_CALLS_PER_MINUTE="1")))
    api("tools", session=lin, expected=401)
    lin = demo.login("lin")
    assert access(lin)["applications"][0]["state"] == "RETIRED"
    api(path, args, lin, 403)
    other = demo.login("lin")
    assert api(path, args, other, 429)["error"] == "RATE_LIMIT"
    admin = demo.login("owner")
    assert api("monitor", session=admin)["counts"]["limited"] == 1
    stop(children[0])
    disconnected = api("monitor", session=admin)
    assert disconnected["network"] in ("ERP_TIMEOUT", "ERP_UNAVAILABLE")
    assert disconnected["tools"] == ["stock_warehouse"] and disconnected["binding"] == "UNKNOWN"
    print("PASS team: grants, roles, isolation, MCP revocation, changes, limits and restart")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        children = []
        try:
            run(tmp, children)
        finally:
            for child in reversed(children):
                stop(child)
