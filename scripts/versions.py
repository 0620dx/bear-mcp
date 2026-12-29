"""Reproducible stock migration demo; synthetic operator accounts only."""
from team import launch

NAME = "stock_live"


def seed(demo):
    api = demo.api
    admin = demo.login("owner")
    try:
        api("connect", dict(name="海外仓 ERP", endpoint=demo.erp + "/inventory"), admin)
        api("drafts", dict(name=NAME, description="查询海外仓可售库存", audience="both",
                           siteKey="site", skuKey="sku", fields=dict(sellable="available", asOf="as_of")), admin)
        api("preview", dict(name=NAME, arguments=dict(site="SA", sku="B-100")), admin)
        api("publish", dict(name=NAME), admin)
        line = api("catalog", session=admin)["tracks"][NAME]
        api("lifecycle", dict(name=NAME, revision=line["revision"], action="link", kind="Skill",
                              consumer="大促前库存巡检（示例）", owner="运营组", field="available"), admin)
    finally:
        api("logout", {}, admin)


if __name__ == "__main__":
    launch(seed, ".bear-versions", "18085", "18086")
