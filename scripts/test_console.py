"""Repeat the demo in a disposable directory. No model, Docker or real robot needed."""
import os
import tempfile
from console_demo import seed
from flow_demo import receiver
from studio import start, stop
from team import Demo
from test_release import freeport


def check(env, children):
    for app in ("SimErp", "Studio"):
        children.append(start(app, env))
    demo = Demo(env)
    seed(demo)
    api = demo.api
    owner, lin = demo.login("owner"), demo.login("lin")
    job, = api("flows", session=owner)["jobs"]
    assert (job["status"], job["low"], job["delivery"]) == ("DONE", 1, "READY")
    for row in job["rows"]:
        assert api("audit/" + row["traceId"], session=owner)["tool"] == "stock_live"
    assert not api("flows", session=lin)["jobs"]
    assert any(a["state"] == "PENDING" for a in api("access", session=owner)["applications"])
    assert len(api("library", session=owner)["entries"]) == 5

    args = dict(site="SA", sku="B-100")
    path = "tools/stock_live"
    ticket = api("client", dict(only="stock_live"), lin)["ticket"]
    assert api(path, args, lin)["data"]["available"] == 24
    api("fixture", dict(quantity=7, slow=False, revoked=[]), erp=True)
    assert api(path, args, ticket)["data"]["available"] == 7
    api("fixture", dict(quantity=7, slow=False, revoked=["lin"]), erp=True)
    for session in (lin, ticket):
        denied = api(path, args, session, 403)
        assert denied["error"] == "ERP_REVOKED" and "data" not in denied
        assert not api("tools", session=session)["tools"]
    trace = "audit/" + denied["traceId"]
    api(trace, session=lin, expected=403)
    stop(children.pop())
    children.append(start("Studio", env))
    owner = demo.login("owner")
    record = api(trace, session=owner)
    assert record["status"] == "ERP_REVOKED" and record["user"] == "lin"
    assert api("flows", session=owner)["jobs"][0]["id"] == job["id"]


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        env = dict(os.environ, BEAR_CONSOLE="1", BEAR_FLOWS="1", BEAR_DATA=folder,
                   BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport(), BEAR_BOT_PORT=freeport())
        children = []
        with receiver(env):
            try:
                check(env, children)
            finally:
                for proc in reversed(children):
                    stop(proc)
    print("PASS console: seed, isolation, 24 -> 7 -> revoked, hidden directory, ticket, audit and restart")
