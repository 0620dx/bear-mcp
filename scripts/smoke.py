"""Run after installDist. No third-party Python packages needed."""
import json
import os
from pathlib import Path
import subprocess
from threading import Timer
from urllib.request import Request, urlopen
from urllib.error import HTTPError

ROOT = Path(__file__).resolve().parents[1]


def lab(profile, name=None, args=None):
    port = int(os.environ["BEAR_LAB_PORT"])
    url = f"http://127.0.0.1:{port}/api/demo/{profile}/tools"
    if name:
        url += "/" + name
    body = None if args is None else json.dumps(args).encode("utf-8")
    req = Request(url, data=body, headers={"Content-Type": "application/json"})
    try:
        response = urlopen(req, timeout=5)
    except HTTPError as error:
        response = error
    with response:
        value = json.load(response)
        print(req.get_method(), url, args, "->", response.status, value, flush=True)
        return response.status, value


def smoke(profile, expected):
    proc = subprocess.Popen(
        ["java", "-Dfile.encoding=UTF-8", "-cp", "build/install/bear-mcp/lib/*",
         "dev.bearmcp.BearMcp"],
        cwd=ROOT, env={**os.environ, "BEAR_DEMO_PROFILE": profile},
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8",
    )
    watchdog = Timer(30, proc.kill)
    watchdog.start()

    def rpc(msg_id, method, **params):
        body = {"jsonrpc": "2.0", "method": method, "params": params}
        if msg_id is not None:
            body["id"] = msg_id
        proc.stdin.write(json.dumps(body) + "\n")
        proc.stdin.flush()
        if msg_id is None:
            return
        while True:
            line = proc.stdout.readline()
            if not line:
                raise RuntimeError("MCP server stopped or timed out")
            reply = json.loads(line)
            if reply.get("id") == msg_id:
                return reply

    def call(i, name, **arguments):
        response = rpc(i, "tools/call", name=name, arguments=arguments)
        if os.getenv("BEAR_LAB_PORT"):
            status, body = lab(profile, name, arguments)
            if response.get("error") or response["result"].get("isError"):
                assert status == 403 and body.get("error") == "FORBIDDEN", body
            else:
                actual = json.loads(response["result"]["content"][0]["text"])
                assert status == 200 and body["data"] == actual["data"], body
        return response

    try:
        init = rpc(1, "initialize", protocolVersion="2024-11-05", capabilities={},
                   clientInfo={"name": "bear-smoke", "version": "1"})
        assert init["result"]["serverInfo"]["name"] == "bear-mcp", init
        rpc(None, "notifications/initialized")
        tools = rpc(2, "tools/list")["result"]["tools"]
        assert {tool["name"] for tool in tools} == expected, tools
        if os.getenv("BEAR_LAB_PORT"):
            status, body = lab(profile)
            assert status == 200 and {t["name"] for t in body["tools"]} == expected, body
        print(profile, sorted(expected), flush=True)
        ok = call(3, "inventory_lookup", site="SA", sku="B-100")["result"]
        inventory = json.loads(ok["content"][0]["text"])
        assert inventory["demo"] and inventory["data"]["available"] == 24, ok
        denied = call(4, "inventory_lookup", site="QA", sku="B-100")
        assert denied.get("error") or denied["result"]["isError"], denied
        ask = call(5, "ask_business_data", site="SA", question="compare_weekly_gmv")
        if "ask_business_data" in expected:
            data = json.loads(ask["result"]["content"][0]["text"])["data"]
            assert sum(c["current"] - c["prior"] for c in data["channels"]) == data["delta"] == -15000
        else:
            assert ask.get("error") or ask["result"]["isError"], ask
        cod = call(6, "cod_reconcile", site="SA", batch="C-001")
        if "cod_reconcile" in expected:
            assert json.loads(cod["result"]["content"][0]["text"])["data"]["difference"] == 300
        else:
            assert cod.get("error") or cod["result"]["isError"], cod
    finally:
        proc.stdin.close()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
        watchdog.cancel()


if __name__ == "__main__":
    smoke("ops", {"inventory_lookup"})
    smoke("analyst", {"inventory_lookup", "ask_business_data"})
    smoke("split", {"inventory_lookup", "ask_business_data"})
    smoke("finance", {"inventory_lookup", "ask_business_data", "cod_reconcile"})
    print("PASS: four independent MCP stdio sessions")
