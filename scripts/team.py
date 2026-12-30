"""Local team demo. Publish sample tools via the same API as the browser, only on first run."""
import json
import os
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from studio import ROOT, address, start, stop


class Demo:
    def __init__(self, env):
        self.erp = address(env, True)
        self.studio = address(env)

    def api(self, path, data=None, session="", expected=200, erp=False):
        url = (self.erp + "/" if erp else self.studio + "/api/") + path
        req = Request(url, data=None if data is None else json.dumps(data).encode(),
                      headers={"Content-Type": "application/json", "Authorization": "Bearer " + session})
        try:
            # BrowserReplay owns a 28 s deadline. Let its structured errors reach the test.
            result = urlopen(req, timeout=34 if path == "hub/test" else 6)
        except HTTPError as err:
            result = err
        with result:
            obj = json.load(result)
            print(req.get_method(), path, result.status, obj.get("error", ""), flush=True)
            if result.status != expected:
                raise RuntimeError(f"{path}: expected {expected}, got {result.status}")
            return obj

    def login(self, user):
        i = ("owner", "lin", "mei").index(user)
        session = self.api("login", dict(user=user, pin=str(7100+i)))["session"]
        code = self.api("code", dict(user=user, pin=str(6100+i)), erp=True)["code"]
        self.api("bind", dict(code=code), session)
        return session

    def seed(self):
        admin = self.login("owner")
        try:
            self.api("connect", dict(name="海外仓 ERP", endpoint=self.erp+"/inventory"), admin)
            for name, audience, desc in [
                ("stock_review", "approval", "临时盘点：按站点与 SKU 查可售库存"),
                ("stock_warehouse", "warehouse", "仓储岗专用：复核当前可售库存"),
            ]:
                self.api("drafts", dict(name=name, description=desc, siteKey="site", skuKey="sku",
                                        audience=audience, fields=dict(sellable="available", asOf="as_of")), admin)
                self.api("preview", dict(name=name, arguments=dict(site="SA", sku="B-100")), admin)
                self.api("publish", dict(name=name), admin)
        finally:
            self.api("logout", {}, admin)


def launch(seed, folder, studio_port, erp_port):
    env = os.environ.copy()
    env.setdefault("BEAR_DATA", str(ROOT / folder))
    env.setdefault("BEAR_STUDIO_PORT", studio_port)
    env.setdefault("BEAR_ERP_PORT", erp_port)
    fresh = not (ROOT / Path(env["BEAR_DATA"]) / "catalog.json").exists()
    children = []
    try:
        for app in ("SimErp", "Studio"):
            children.append(start(app, env))
        demo = Demo(env)
        if fresh:
            seed(demo)
        print(f"Ready: {demo.studio}/   ERP: {demo.erp}/   Ctrl+C to stop", flush=True)
        while all(p.poll() is None for p in children):
            time.sleep(1)
        raise RuntimeError("A service stopped")
    except KeyboardInterrupt:
        pass
    finally:
        for child in reversed(children):
            stop(child)


if __name__ == "__main__":
    launch(Demo.seed, ".bear-team", "18083", "18084")
