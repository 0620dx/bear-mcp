"""Integrated local demo: one command, isolated data, no external notifications."""
import argparse
import os
import socket
import time
from pathlib import Path
from flow_demo import receiver, seed as seed_flows
from studio import ROOT
from team import launch


def seed(demo):
    seed_flows(demo)
    api = demo.api
    admin = demo.login("owner")
    try:
        name = "stock_review"
        api("drafts", dict(name=name, description="大促前临时复核可售库存", siteKey="site", skuKey="sku",
                           fields=dict(sellable="available", asOf="as_of"), audience="approval"), admin)
        api("preview", dict(name=name, arguments=dict(site="SA", sku="B-100")), admin)
        api("publish", dict(name=name), admin)
        # Produce the first task and traces via real APIs, never insert precomputed results.
        req = dict(requestId="opening-check")
        for _ in range(30):
            result = api("tools/flow_stock", req, admin)
            if result["status"] == "DONE":
                break
            time.sleep(.25)
        else:
            raise RuntimeError("Opening check did not complete")
    finally:
        api("logout", {}, admin)
    mei = demo.login("mei")
    try:
        api("tools/stock_live", dict(site="QA", sku="B-100"), mei)
        api("request", dict(tool=name, minutes=60, reason="大促前复核卡塔尔站备货"), mei)
    finally:
        api("logout", {}, mei)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--take", help="new recording folder name (letters or digits, no overwrites)")
    args = parser.parse_args()
    env = os.environ
    env.update(BEAR_FLOWS="1", BEAR_CONSOLE="1")
    env.setdefault("BEAR_STUDIO_PORT", "18092")
    env.setdefault("BEAR_ERP_PORT", "18093")
    env.setdefault("BEAR_BOT_PORT", "18094")
    ports = [int(env[k]) for k in ("BEAR_STUDIO_PORT","BEAR_ERP_PORT","BEAR_BOT_PORT")]
    if len(set(ports)) != 3 or not all(1024 < p < 65536 for p in ports):
        parser.error("Choose three distinct ports between 1025 and 65535")
    for port in ports:
        with socket.socket() as probe:
            try:
                probe.bind(("127.0.0.1",port))
            except OSError:
                parser.error(f"Port {port} in use. Stop the running demo or change the port.")
    folder = ROOT / Path(env.get("BEAR_DATA",".bear-console"))
    if args.take:
        if not args.take.isascii() or not args.take.isalnum() or len(args.take)>32:
            parser.error("Use a short name such as take02")
        folder = folder / ("take-"+args.take)
        if folder.exists():
            parser.error("Recording exists. Choose a fresh name.")
    env["BEAR_DATA"] = str(folder)
    pending = folder / "initializing"
    if pending.exists():
        parser.error("Previous setup was interrupted. Use --take with a new name.")
    fresh = not (folder / "catalog.json").exists()

    def setup(demo):
        if not fresh:
            raise RuntimeError("Unexpected catalog change")
        pending.touch(exist_ok=False)
        seed(demo)
        pending.unlink()

    with receiver(env):
        launch(setup, ".bear-console", "18092", "18093")


if __name__=="__main__":
    main()
