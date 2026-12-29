"""Synthetic resource library for stock inspections."""
from team import launch
from versions import NAME


def material(slug, kind, title, body, english="", tool=NAME):
    return dict(action="publish", id=slug, version=0, kind=kind, title=title, body=body, english=english,
                tool=tool, pin=1, start="2020-01-01", end="2099-12-31")


def seed(demo):
    api = demo.api
    owner = demo.login("owner")
    try:
        api("connect", dict(name="海外仓 ERP", endpoint=demo.erp+"/inventory"), owner)
        for name, audience in [(NAME, "both"), ("stock_warehouse", "warehouse")]:
            api("drafts", dict(name=name, description="读取当前站点可售库存", siteKey="site", skuKey="sku",
                               fields=dict(sellable="available", asOf="as_of"), audience=audience), owner)
            api("preview", dict(name=name, arguments=dict(site="SA", sku="B-100")), owner)
            api("publish", dict(name=name), owner)
        entries = [
            material("stock-check","skill","大促前库存巡检",
                     "1. 确认本人站点，逐项查询实时可售库存，保留快照时间与调用编号。\n"
                     "2. 区分零库存、SKU 无匹配与接口超时。查询失败不得当成零库存。\n"
                     "3. 仅在提供近七天销量且大于零时计算覆盖天数。只列待核查项，不自动补货。"),
            material("stock-note","prompt","库存核对通知",
                     "站点 {{site}} 的 {{sku}} 当前可售 {{quantity}} 件。数据时间：{{asOf}}。",
                     "Site {{site}}: {{sku}} has {{quantity}} units available as of {{asOf}}."),
            material("days-cover","metric","库存覆盖天数",
                     "可售件数 × 7 ÷ 过去七天销量合计，保留两位小数。销量缺失或为零时不估算。"
                     "这是计算口径，不代表实际库存。"),
            material("stock-fields","dictionary","库存字段字典",
                     "available：可售件数，零表示确认无货；as_of：模拟 ERP 本次读取时间（UTC）。"),
            material("warehouse-check","sop","仓储岗复核流程",
                     "核对站点与商品编码，复查库存快照。存在差异时保留调用编号交由仓储岗复核，不修改库存。",
                     tool="stock_warehouse")
        ]
        for entry in entries:
            api("library", entry, owner)
    finally:
        api("logout", {}, owner)


if __name__ == "__main__":
    launch(seed, ".bear-library", "18087", "18088")
