"""Optional, interactive test-group delivery. Not imported by Studio or the demo server."""
import argparse
import getpass
import http.client
import json
import os
import re
import sqlite3
from contextlib import closing
from pathlib import Path
from urllib.parse import urlsplit
from studio import ROOT
from team import Demo


def destination(channel, webhook):
    parsed = urlsplit(webhook)
    if parsed.scheme != "https" or parsed.fragment:
        raise ValueError("Invalid test webhook")
    if (channel == "feishu" and parsed.netloc == "open.feishu.cn" and not parsed.query
            and re.fullmatch(r"/open-apis/bot/v2/hook/[a-zA-Z0-9_-]{16,120}", parsed.path)):
        return parsed.netloc, parsed.path
    if (channel == "wecom" and parsed.netloc == "qyapi.weixin.qq.com" and parsed.path == "/cgi-bin/webhook/send"
            and re.fullmatch("key=[a-zA-Z0-9_-]{16,120}", parsed.query)):
        return parsed.netloc, parsed.path+"?"+parsed.query
    raise ValueError("Not an allowed test webhook")


def latest(demo, session, job_id):
    jobs = demo.api("flows",session=session)["jobs"]
    job = next((j for j in jobs if j["id"] == job_id), None)
    if (not job or job.get("user") != "owner" or job.get("sender") != "owner" or job["site"] != "SA"
            or job["status"] != "DONE" or job["delivery"] != "SENT"):
        raise ValueError("Choose a current owner job first confirmed in the local inbox")
    # Never forward free-form labels, user text, SKU, IDs, links or arbitrary webhook parameters.
    total, low, unknown = len(job["rows"]), job["low"], job["unknown"]
    if not (1 <= total <= 8 and type(low) is int and type(unknown) is int and 0 <= low <= total
            and 0 <= unknown <= total-low):
        raise ValueError("Invalid summary")
    text = f"【Bear MCP 合成测试】SA 站库存巡检：共 {total} 项，低库存 {low} 项，待核实 {unknown} 项。"
    return job["channel"], text


def deliver(db, job, channel, text, webhook):
    host, path = destination(channel,webhook)
    db.execute("CREATE TABLE IF NOT EXISTS external (job TEXT PRIMARY KEY, status TEXT)")
    # Mark uncertain before the request: a crash must never trigger blind redelivery.
    cursor = db.execute("INSERT OR IGNORE INTO external VALUES(?, 'UNKNOWN')", (job,))
    db.commit()
    if not cursor.rowcount:
        return "ALREADY_ATTEMPTED"
    feishu = channel == "feishu"
    payload = {"msg_type":"text","content":{"text":text}} if feishu else {"msgtype":"text","text":{"content":text}}
    state = "UNKNOWN"
    try:
        with closing(http.client.HTTPSConnection(host,timeout=6)) as conn:
            conn.request("POST",path,json.dumps(payload,ensure_ascii=False).encode(),{"Content-Type":"application/json"})
            response = conn.getresponse()
            if response.status == 200:
                reply = json.loads(response.read(32768))
                if isinstance(reply,dict):
                    code = reply.get("code" if feishu else "errcode")
                    if type(code) is int:
                        state = "ACCEPTED" if code == 0 else "REJECTED"
    except (OSError, ValueError, http.client.HTTPException):
        pass
    db.execute("UPDATE external SET status=? WHERE job=?", (state, job))
    db.commit()
    return state


def main():
    parser = argparse.ArgumentParser(description="One synthetic summary to your own test-group bot")
    parser.add_argument("job",help="full owner job ID from the workflow page")
    args = parser.parse_args()
    env = os.environ.copy()
    env.setdefault("BEAR_STUDIO_PORT","18089")
    env.setdefault("BEAR_ERP_PORT","18090")
    demo = Demo(env)
    session = demo.login("owner")
    try:
        channel,text = latest(demo,session,args.job)
        print("REAL network request to your test group only. Channel:",channel)
        print(text)
        webhook = getpass.getpass("Test webhook URL (not saved): ").strip()
        host,_ = destination(channel,webhook)
        print("Destination:",host,"/ verify the group attached to your bot.")
        if input("Type SEND TEST to send exactly this summary: ") != "SEND TEST":
            return
        if latest(demo,session,args.job) != (channel,text):
            raise ValueError("Job changed")
        dbfile = ROOT / Path(env.get("BEAR_DATA",".bear-flows")) / "test-delivery.db"
        with closing(sqlite3.connect(dbfile)) as db:
            print(deliver(db,args.job,channel,text,webhook))
    finally:
        demo.api("logout",{},session)


if __name__=="__main__":
    main()
