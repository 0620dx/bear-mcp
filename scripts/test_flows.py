"""Loopback worker, delegated ERP and two mock robot formats; no external requests."""
import os
import sqlite3
import tempfile
import time
from threading import Event
from unittest.mock import patch
from send_test_alert import deliver, latest, destination
import json
from contextlib import closing
from concurrent.futures import ThreadPoolExecutor
from flow_demo import receiver, seed, flow
from studio import start, stop
from team import Demo
from test_release import freeport


def run(env, children, inbox, lose_ack):
    for entry in ("SimErp", "Studio"):
        children.append(start(entry, env))
    demo = Demo(env)
    api = demo.api
    seed(demo)
    owner, lin, mei = map(demo.login, ("owner","lin","mei"))

    def jobs(token):
        return api("flows", session=token)["jobs"]

    def submit(key, user=None, name="flow_stock"):
        return api("tools/"+name, dict(requestId=key), user or owner)

    def wait(jid, user=None, status="DONE", limit=10):
        end = time.monotonic()+limit
        while time.monotonic() < end:
            for job in jobs(user or owner):
                if job["id"] == jid and job["status"] == status:
                    return job
            time.sleep(.3)
        raise AssertionError((jid,status))

    def fix(slow=False, revoked=()):
        api("fixture", dict(quantity=24, slow=slow, revoked=list(revoked)), erp=True)

    def confirm(jid, reject=False, who=None, expected=200):
        return api("flows/send",dict(id=jid, confirm=True,simulateFailure=reject),who or owner,expected)

    def messages():
        with closing(sqlite3.connect(inbox)) as db:
            return db.execute("SELECT channel, body FROM inbox ORDER BY rowid").fetchall()

    def retry(jid, who=None):
        return api("flows/job",dict(id=jid,action="retry"),who or owner)

    api("flows", flow("flow_other"), lin, 403)
    api("flows", flow("flow_order", skus=[]), owner, 400)
    api("flows", flow("flow_skip",skus=["B-100"]), owner)
    api("flows", flow("flow_partial", skus=["UNKNOWN"],failure="REVIEW",channel="wecom"), owner)
    api("flows", flow("flow_long", skus=["B-100","B-200","X","Y","Z"],failure="REVIEW"), owner)
    api("flows", flow("flow_limited",tool="stock_warehouse"), owner)
    api("flows", flow("flow_partial"), owner, 409)
    api("tools/flow_limited",dict(requestId="test"),lin,403)
    assert "flow_limited" not in [t["name"] for t in api("tools",session=lin)["tools"]]
    issued=api("client",dict(only="flow_stock"),lin)
    token=issued["ticket"]
    assert [t["name"] for t in api("tools",session=token)["tools"]] == ["flow_stock"]
    api("flows",session=token,expected=403)
    api("tools/stock_live",dict(site="SA",sku="B-100"),token,403)
    api("tools/flow_stock",dict(requestId="test",user="owner"),token,400)
    task=submit("lin01",token)
    assert submit("lin01",lin)["id"] == task["id"]
    assert not jobs(owner) and not jobs(mei)
    api("flows/job",dict(id=task["id"],action="cancel"),mei,404)
    api("revoke-client",dict(id=issued["id"]),lin)
    assert wait(task["id"],lin,"FAILED")["rows"] == []
    retry(task["id"],lin)
    assert wait(task["id"],lin)["low"] == 1
    confirm(task["id"],who=lin,expected=403)
    assert not messages()

    qa=submit("site01",mei)
    result=wait(qa["id"],mei)
    assert result["site"]=="QA" and result["rows"][0]["quantity"]==12
    cancel=submit("cancel")
    api("flows/job",dict(id=cancel["id"],action="cancel"),owner)
    assert submit("cancel")["status"]=="CANCELLED"
    blocked=submit("blocked",lin)
    fix(revoked=["lin"])
    time.sleep(1.1)
    api("flows",session=lin,expected=403)
    fix()
    assert wait(blocked["id"],lin,"FAILED")["rows"]==[]
    fix(slow=True)
    timeout=submit("late")
    assert wait(timeout["id"],status="FAILED")["error"]=="ERP_TIMEOUT"
    fix()
    retry(timeout["id"])
    ready=wait(timeout["id"])
    assert ready["attempt"]==2 and ready["delivery"]=="READY" and not messages()
    api("flows/send",dict(id=ready["id"],confirm=False,simulateFailure=False),owner,400)
    assert confirm(ready["id"],True)["delivery"]=="REJECTED" and not messages()
    assert submit("late")["status"]=="DONE"
    with ThreadPoolExecutor(max_workers=2) as pool:
        def race(_):
            try:
                return confirm(ready["id"])["delivery"]
            except RuntimeError as error:
                assert "got 409" in str(error)
                return "DUPLICATE"
        assert sorted(pool.map(race,range(2)))==["DUPLICATE","SENT"]
    confirm(ready["id"],expected=409)
    assert len(messages())==1 and messages()[0][0]=="/feishu" and "B-100" not in messages()[0][1]
    assert submit("late")["sendCount"]==2
    partial=wait(submit("missing",name="flow_partial")["id"])
    assert partial["unknown"]==1 and "quantity" not in partial["rows"][0]
    assert confirm(partial["id"])["delivery"]=="SENT" and messages()[1][0]=="/wecom"
    # Exercise the optional CLI adapter with HTTPS replaced, never contact external groups.
    with closing(sqlite3.connect(":memory:")) as db, patch("http.client.HTTPSConnection") as https:
        for j,host,path,key in [(ready,"open.feishu.cn","/open-apis/bot/v2/hook/","code"),
                                (partial,"qyapi.weixin.qq.com","/cgi-bin/webhook/send?key=","errcode")]:
            channel,text=latest(demo,owner,j["id"])
            assert "B-100" not in text and "合成测试" in text
            endpoint="https://"+host+path+"x"*20
            response=https.return_value.getresponse.return_value
            response.status=200
            response.read.return_value=json.dumps({key:0}).encode()
            assert deliver(db,j["id"],channel,text,endpoint)=="ACCEPTED"
            assert deliver(db,j["id"],channel,text,endpoint)=="ALREADY_ATTEMPTED"
            assert https.call_args.args==(host,)
            assert https.return_value.request.call_args.args[1]==path+"x"*20
        assert https.return_value.request.call_count==2
        for url in ["https://example.com/test","http://open.feishu.cn/","https://open.feishu.cn@invalid.test/"]:
            try:
                destination("feishu",url)
            except ValueError:
                continue
            raise AssertionError("Unapproved URL")
    print("PASS test-group adapters offline, HTTPS mocked")
    skipped=wait(submit("skip",name="flow_skip")["id"])
    assert skipped["delivery"]=="SKIPPED"
    confirm(skipped["id"],expected=409)
    clock=dict(name="flow_stock",when="once")
    api("flows/clock",clock,lin,403)
    api("flows/clock",dict(clock,name="flow_limited"),owner,403)
    api("flows/clock",dict(clock,when="25:00"),owner,400)
    api("flows/clock",dict(clock,when="09:30"),owner)
    api("flows/clock",clock,owner)
    end=time.monotonic()+12
    while time.monotonic()<end and not any(j["user"]=="watch" and j["status"]=="DONE" for j in jobs(owner)):
        time.sleep(.5)
    timed=next(j for j in jobs(owner) if j["user"]=="watch")
    assert timed["delivery"]=="READY" and len(messages())==2
    assert api("audit/"+timed["rows"][0]["traceId"],session=owner)["user"]=="watch"
    fix(revoked=["watch"])
    confirm(timed["id"],expected=403)
    fix()
    api("flows/clock",dict(clock,when="off"),owner)
    confirm(timed["id"],expected=409)

    task=submit("restart",name="flow_long")
    time.sleep(1.1)
    assert submit("restart",name="flow_long")["status"]=="RUNNING"
    stop(children.pop())
    children.append(start("Studio",env))
    owner=demo.login("owner")
    assert submit("restart",name="flow_long")["status"]=="PAUSED"
    retry(task["id"])
    assert wait(task["id"])["attempt"]==2
    confirm(ready["id"],expected=409)
    assert len(messages())==2
    lost=wait(submit("lost-ack")["id"])
    lose_ack.set()
    assert confirm(lost["id"])["delivery"]=="UNKNOWN"
    confirm(lost["id"],expected=409)
    assert len(messages())==3
    print("PASS acknowledgement lost: one receipt and no automatic or manual replay")
    api("disable",dict(name="stock_live"),owner)
    api("tools/flow_stock",dict(requestId="late"),owner,403)
    assert not jobs(owner)
    print("PASS flows: scoped tickets, dedupe, cancel, revoke, retry, masked messages, independent timer, restart")


if __name__=="__main__":
    with tempfile.TemporaryDirectory() as tmp:
        env=dict(os.environ,BEAR_FLOWS="1",BEAR_DATA=tmp,BEAR_BOT_PORT=freeport(),
                 BEAR_STUDIO_PORT=freeport(),BEAR_ERP_PORT=freeport())
        children=[]
        lose_ack=Event()
        with receiver(env,lose_ack) as inbox:
            try:
                run(env,children,inbox,lose_ack)
            finally:
                for child in reversed(children):
                    stop(child)
