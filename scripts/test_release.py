"""End-to-end tests: real loopback HTTP, independent ERP and live MCP, synthetic fixtures."""
import json
import os
import socket
import subprocess as sp
import tempfile
from pathlib import Path
from threading import Timer
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from studio import address, start, spawn, stop


def freeport():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return str(sock.getsockname()[1])


def run(folder, procs):
    env = dict(os.environ, BEAR_DATA=folder, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport())
    erp, studio = address(env, True), address(env)
    procs.append(start("SimErp", env))
    procs.append(start("Studio", env))

    def api(path, data=None, session="", expected=200, origin=studio):
        url = origin + ("/api" if origin == studio else "") + "/" + path
        req = Request(url, data=None if data is None else json.dumps(data).encode(),
                      headers={"Content-Type": "application/json", "Authorization": "Bearer " + session})
        try:
            result = urlopen(req, timeout=6)
        except HTTPError as err:
            result = err
        with result:
            obj = json.load(result)
            print(req.get_method(), path, result.status, obj.get("error", ""), flush=True)
            assert result.status == expected, (path, result.status, expected)
            return obj

    def source(path, data, **kwargs):
        return api(path, data, origin=erp, **kwargs)

    def fix(qty=24, revoked=False, slow=False):
        source("fixture", dict(quantity=qty, slow=slow, revoked=["lin"] if revoked else []))

    def login(user):
        idx = ["owner", "lin", "mei"].index(user)
        session = api("login", dict(user=user, pin=str(7100+idx)))["session"]
        code = source("code", dict(user=user, pin=str(6100+idx)))["code"]
        api("bind", dict(code=code), session)
        api("bind", dict(code=code), session, 400)
        return session

    admin, lin, mei = map(login, ("owner", "lin", "mei"))
    pin = source("code", dict(user="mei", pin="6102"))["code"]
    api("bind", dict(code=pin), lin, 403)
    api("catalog", session=lin, expected=403)
    api("tools", expected=401)
    api("connect", dict(name="Demo", endpoint=studio+"/inventory"), admin, 400)
    api("connect", dict(name="Demo", endpoint=erp+"/inventory"), admin)
    ticket = api("client", {}, lin)["ticket"]
    api("catalog", session=ticket, expected=403)
    mcp = spawn("LiveStdio", dict(env, BEAR_TOOL_TICKET=ticket), stdin=sp.PIPE, stdout=sp.PIPE,
                text=True, encoding="utf8")
    procs.append(mcp)
    timer = Timer(50, mcp.kill)
    timer.daemon = True
    timer.start()
    ids = iter(range(1, 200))

    def rpc(method, **params):
        req = dict(jsonrpc="2.0", method=method, params=params)
        if not method.startswith("notifications/"):
            req["id"] = next(ids)
        mcp.stdin.write(json.dumps(req)+"\n")
        mcp.stdin.flush()
        if "id" in req:
            res = json.loads(mcp.stdout.readline())
            assert res["id"] == req["id"]
            print("MCP", method, "id", req["id"])
            return res["result"]

    rpc("initialize", protocolVersion="2025-06-18", clientInfo=dict(name="integration", version="1"), capabilities={})
    rpc("notifications/initialized")
    name = "stock_live"
    key = dict(name=name)
    inputs = dict(market="SA", product="B-100")
    tool = dict(**key, description="Stock lookup", siteKey="market", skuKey="product",
                fields=dict(sellable="qty", asOf="snapshot"), audience="both")
    path = "tools/" + name
    api("drafts", dict(tool, fields={**tool["fields"], "internalCost":"price"}), admin, 400)
    api("drafts", tool, admin)
    assert not rpc("tools/list")["tools"]
    api("publish", key, admin, 409)
    for sku, code in [("UNKNOWN",404), ("B-200",200), ("B-100",200)]:
        value = api("preview", dict(**key, arguments=dict(inputs,product=sku)),admin,code)
        if code == 200:
            assert value["data"]["qty"] == (0 if sku == "B-200" else 24)
            assert set(value["data"]) == {"qty","snapshot"}
    api("preview", dict(**key, arguments=dict(inputs,market="QA")), admin, 403)
    api("drafts", tool, admin)
    api("publish", key, admin, 409)
    api("preview", dict(**key, arguments=inputs), admin)
    api("publish", key, admin)
    assert rpc("tools/list")["tools"] == api("tools", session=lin)["tools"]
    api(path, dict(inputs, user="owner"), lin, 400)
    api(path, inputs, mei, 403)
    assert api(path, dict(inputs, market="QA"), mei)["data"]["qty"] == 12
    for qty in (24, 7):
        fix(qty)
        assert api(path,inputs,lin)["data"]["qty"] == qty
        answer = rpc("tools/call", name=name, arguments=inputs)["structuredContent"]
        assert answer["data"]["qty"] == qty and set(answer["data"]) == {"qty","snapshot"}
        print("PARITY: SA/B-100",qty)
    fix(slow=True)
    assert api(path,inputs,lin,504)["error"] == "ERP_TIMEOUT"
    fix(revoked=True)
    assert not rpc("tools/list")["tools"] and not api("tools", session=lin)["tools"]
    trace = api(path,inputs,lin,403)["traceId"]
    assert rpc("tools/call",name=name,arguments=inputs)["isError"]
    assert api("audit/"+trace,session=admin)["status"] == "ERP_REVOKED"
    fix()
    api("disable",key,admin)
    assert not rpc("tools/list")["tools"]
    api(path,inputs,lin,403)
    api("preview",dict(**key,arguments=inputs),admin)
    api("publish",key,admin)
    api("unbind",{},lin)
    api(path,inputs,lin,403)
    api(path,inputs,ticket,401)
    timer.cancel()
    stop(mcp)
    lin = login("lin")
    narrow = api("client", {"only": name}, lin)["ticket"]
    for tag, audience in [("limited", "mei"), ("another", "both")]:
        api("drafts", dict(tool,name=tag,audience=audience), admin)
        api("preview", dict(name=tag,arguments=inputs),admin)
        api("publish", dict(name=tag),admin)
    assert api("tools/limited",inputs,lin,403)["error"] == "PLATFORM_DENIED"
    assert api("tools/another",inputs,narrow,403)["error"] == "CLIENT_DENIED"
    assert [t["name"] for t in api("tools",session=narrow)["tools"]] == [name]
    api("logout",{},lin)
    api(path,inputs,narrow,401)
    stop(procs[1])
    procs.append(start("Studio",env))
    api("tools", session=admin, expected=401)
    admin = login("owner")
    assert api("catalog", session=admin)["tools"][name]["status"] == "LIVE"
    assert api("audit/"+trace,session=admin)["user"] == "lin"
    stop(procs[0])
    assert not api("tools",session=admin)["tools"]
    api(path,inputs,admin,503)
    for f in Path(folder).glob("*.json*"):
        raw=f.read_text(encoding="utf8")
        assert not any(secret in raw for secret in (lin,mei,ticket,admin,"internalCost","fixture-private"))
    print("PASS: 9 release items | 24 -> 7 -> timeout -> revoked -> disabled -> restart -> ERP offline")


if __name__ == "__main__":
    children=[]
    with tempfile.TemporaryDirectory() as tmp:
        try:
            run(tmp,children)
        finally:
            for child in reversed(children):
                stop(child)
