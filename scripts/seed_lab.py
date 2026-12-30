"""Optional local examples: never replace or change an existing tool. Run after start-lab.cmd."""
from team import Demo


EXAMPLES = [
    ("hub_demo_tracking", "shipments", "按运单号查承运商、物流状态和最新城市", "both",
     ["trackingNo", "carrier", "state", "lastEvent.city"]),
    ("hub_demo_price", "prices", "按 SKU 查本站销售价、币种和促销状态", "both",
     ["sku", "salePrice", "currency", "promotion"]),
    ("hub_demo_payment", "payments", "按收款单核对支付方式和实收金额，仅限维护人", "owner",
     ["paymentNo", "method", "paid", "currency", "settled"]),
    ("hub_demo_batch", "batches", "核对仓库批次的可用数和占用数", "lin",
     ["batchNo", "warehouse", "available", "reserved"]),
]


def seed(demo):
    api = demo.api
    owner = demo.login("owner")
    try:
        hub = api("hub", session=owner)
        existing = {t["name"] for t in hub["items"]}
        sources = {s["id"]: s for s in hub["sources"]}
        for name, key, description, audience, fields in EXAMPLES:
            if name in existing:
                print("SKIP", name)
                continue
            ep = sources[key]
            args = ep["inputs"]
            api("hub/probe", dict(url=ep["url"], arguments=args, auth="bound"), owner)
            body = dict(name=name, description=description, audience=audience, source=key,
                        inputs={k: k for k in args}, revision="", recording=None,
                        outputs={"data."+k: k.split(".")[-1] for k in fields})
            saved = api("hub/save", body, owner)
            ref = dict(name=name, revision=saved["revision"])
            preview = api("hub/test", dict(ref, arguments=args), owner)
            print(name, preview["data"])
            api("hub/publish", ref, owner)
    finally:
        api("logout", {}, owner)


if __name__ == "__main__":
    seed(Demo(dict(BEAR_STUDIO_PORT=18112, BEAR_ERP_PORT=18113)))
