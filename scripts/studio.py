"""Run both local processes after Gradle installDist. Python 3.9+, no pip dependencies."""
import json
import os
import subprocess
import time
from pathlib import Path
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / "build/install/bear-mcp/lib"


def spawn(entry, env, **options):
    if not list(LIB.glob("bear-mcp-*.jar")):
        raise RuntimeError("Run gradlew installDist first")
    return subprocess.Popen(["java", "-Dfile.encoding=UTF-8", "-cp", str(LIB / "*"),
                             "dev.bearmcp.release." + entry], cwd=ROOT, env=env, **options)


def address(env, erp=False):
    port = env.get("BEAR_ERP_PORT", "18082") if erp else env.get("BEAR_STUDIO_PORT", "18081")
    return "http://127.0.0.1:" + str(int(port))


def start(entry, env):
    proc = spawn(entry, env)
    erp = entry == "SimErp"
    for _ in range(100):
        if proc.poll() is not None:
            raise RuntimeError(entry + " failed to start")
        try:
            with urlopen(address(env, erp) + ("/status" if erp else "/health"), timeout=1) as res:
                if json.load(res)["service"] == ("bear-erp" if erp else "bear-studio"):
                    return proc
        except (OSError, KeyError, ValueError):
            pass
        time.sleep(.1)
    stop(proc)
    raise RuntimeError(entry + " not ready")


def stop(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(4)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


if __name__ == "__main__":
    env = os.environ.copy()
    children = []
    try:
        for app in ("SimErp", "Studio"):
            children.append(start(app, env))
        print(f"Ready: {address(env)}/   ERP: {address(env, True)}/   Ctrl+C to stop", flush=True)
        while all(p.poll() is None for p in children):
            time.sleep(1)
        raise RuntimeError("A service stopped")
    except KeyboardInterrupt:
        pass
    finally:
        for child in reversed(children):
            stop(child)
