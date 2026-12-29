"""End-to-end resource permissions and stock checks, no model or external ERP needed."""
import os
import tempfile
from library_demo import material, seed, NAME
from studio import start, stop
from team import Demo
from test_release import freeport


def run(env, children):
    for entry in ("SimErp", "Studio"):
        children.append(start(entry, env))
    demo = Demo(env)
    seed(demo)
    api = demo.api
    owner, lin, mei = map(demo.login, ["owner","lin","mei"])

    def library(session):
        return {row["item"]["id"]:row for row in api("library", session=session)["entries"]}

    def fix(quantity=24, slow=False, denied=False):
        api("fixture", dict(quantity=quantity, slow=slow, revoked=["lin"] if denied else []), erp=True)

    skill = dict(id="stock-check", version=1)
    batch = dict(**skill, language="zh", rows=[dict(sku="B-100", sold7=42),dict(sku="B-200", sold7=7),
                                               dict(sku="UNKNOWN", sold7=None)])
    assert "warehouse-check" not in library(lin)
    assert all("history" not in row for row in library(mei).values())
    api("role", dict(user="lin", role="warehouse"), owner)
    assert "warehouse-check" in library(lin) and "warehouse-check" not in library(mei)
    api("role", dict(user="lin", role="operator"), owner)
    ticket = api("client", dict(only=NAME), lin)["ticket"]
    api("library", session=ticket, expected=403)
    api("download", skill, ticket, 403)
    file = api("download", skill, lin)
    assert file["filename"] == "SKILL.md" and file["markdown"].startswith("---\nname: stock-check\n")
    assert NAME+"\u0060 v1" in file["markdown"]
    assert not any(s in file["markdown"] for s in [lin, owner, ticket])
    api("inspect", dict(batch, site="QA"), lin, 400)
    api("inspect", dict(batch, rows=batch["rows"]*2), lin, 400)
    api("inspect", dict(batch, rows=[dict(sku="B-100",sold7=-1)]), lin, 400)
    results = api("inspect", batch, lin)["results"]
    assert results[0]["quantity"] == 24 and results[0]["days"] == 4
    assert results[1]["quantity"] == 0 and results[1]["status"] == "OUT"
    assert results[2]["status"] == "SKU_NOT_FOUND" and "quantity" not in results[2]
    for r in results:
        event = api("audit/"+r["traceId"], session=owner)
        assert event["user"] == "lin" and event["tool"] == NAME
    assert api("inspect", batch, mei)["results"][0]["quantity"] == 12
    for sales, status in [(None,"NO_SALES_DATA"),(0,"NO_SALES")]:
        row = api("inspect", dict(batch, rows=[dict(sku="B-100",sold7=sales)]), lin)["results"][0]
        assert row["status"] == status and "days" not in row
    fix(slow=True)
    row = api("inspect", dict(batch, rows=batch["rows"][:1]), lin)["results"][0]
    assert row["status"] == "ERP_TIMEOUT" and "quantity" not in row
    fix(denied=True)
    api("download", skill, lin, 403)
    api("inspect", batch, lin, 403)
    api("library", session=lin, expected=403)
    fix(quantity=7)
    prompt = dict(id="stock-note",version=1,language="en",rows=batch["rows"][:1])
    assert "7 units" in api("inspect",prompt,lin)["results"][0]["text"]
    update = dict(library(owner)["stock-note"]["item"],action="publish",english="Stock: {{quantity}}")
    update.pop("enabled")
    api("library",update,lin,403)
    api("library",dict(update,english="{{token}}"),owner,400)
    api("library",update,owner)
    api("library",update,owner,409)
    api("inspect",prompt,lin,409)
    assert api("inspect",dict(prompt,version=2),lin)["results"][0]["text"] == "Stock: 7"
    api("library",dict(id="stock-note",version=2,action="restore",target=1),owner)
    assert "7 units" in api("inspect",dict(prompt,version=3),lin)["results"][0]["text"]
    expired = dict(material("old-rule","metric","过期资料","不得使用"),end="2021-01-01")
    api("library",expired,owner)
    assert "old-rule" not in library(lin) and library(owner)["old-rule"]["status"] == "EXPIRED"
    api("inspect",dict(batch,id="old-rule"),lin,404)
    api("library",dict(expired,id="later",start="2098-01-01",end="2099-01-01"),owner)
    assert "later" not in library(lin) and library(owner)["later"]["status"] == "FUTURE"
    api("library",dict(expired,id="bad-date",start="2021-02-30"),owner,400)
    api("inspect",dict(batch,id="days-cover"),lin,400)
    api("library",dict(skill,action="withdraw"),owner)
    api("download",skill,lin,404)
    api("library",dict(id="stock-check",version=2,action="restore",target=1),owner)
    fix()
    stop(children.pop())
    children.append(start("Studio", env))
    owner, lin, mei = map(demo.login, ["owner","lin","mei"])
    assert library(lin)["stock-note"]["item"]["version"] == 3
    assert len(library(owner)["stock-check"]["history"]) == 3
    skill["version"] = 3
    api("download",skill,lin)

    def move(action, **values):
        track = api("catalog",session=owner)["tracks"][NAME]
        api("lifecycle",dict(name=NAME,action=action,revision=track["revision"],**values),owner)

    tool = api("catalog",session=owner)["tools"][NAME]
    tool.pop("status")
    tool["source"] = "/inventory/v2"
    move("stage",tool=tool)
    move("test")
    move("pilot",user="lin")
    api("download",skill,lin,404)
    api("download",skill,mei)
    move("release")
    api("download",skill,mei,404)
    assert library(owner)["stock-check"]["status"] == "DRIFT"
    api("library",dict(skill,action="restore",target=1),owner,409)
    rebound = dict(library(owner)["stock-check"]["item"],action="publish",pin=2)
    rebound.pop("enabled")
    api("library",rebound,owner)
    api("download",dict(skill,version=4),mei)
    api("disable",dict(name=NAME),owner)
    api("download",dict(skill,version=4),mei,404)
    print("PASS resources: permission, download, template versions, expiry, site, stock, timeout, restart, pilot drift")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        children = []
        try:
            run(dict(os.environ, BEAR_DATA=tmp, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport()), children)
        finally:
            for child in reversed(children):
                stop(child)
