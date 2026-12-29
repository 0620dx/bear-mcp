"""Optional check with the independent MCP Python SDK. No robot credentials required."""
import asyncio
import os
import tempfile
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from studio import LIB, start, stop
from team import Demo
from test_release import freeport
from flow_demo import seed


async def check(env):
    demo = Demo(env)
    seed(demo)
    owner = demo.login("owner")
    ticket = demo.api("client", dict(only="flow_stock"), owner)["ticket"]
    server = StdioServerParameters(command="java",
        args=["-Dfile.encoding=UTF-8", "-cp", str(LIB / "*"), "dev.bearmcp.release.LiveStdio"],
        env={"BEAR_TOOL_TICKET":ticket, "BEAR_STUDIO_PORT":env["BEAR_STUDIO_PORT"]})
    async with stdio_client(server) as (read, write), ClientSession(read, write) as client:
        await client.initialize()
        assert [t.name for t in (await client.list_tools()).tools] == ["flow_stock"]
        assert (await client.call_tool("flow_stock", {"requestId":"demo", "confirm":True})).isError
        job_id = None
        for _ in range(25):
            result = await client.call_tool("flow_stock", {"requestId":"demo-1"})
            assert not result.isError
            job = result.structuredContent
            job_id = job_id or job["id"]
            assert job_id == job["id"]
            print("SDK",job["status"],len(job["rows"]),job["delivery"])
            if job["status"] == "DONE":
                break
            await asyncio.sleep(.3)
        assert job["delivery"] == "READY" and job["sendCount"] == 0 and job["low"] == 1
        assert [row["quantity"] for row in job["rows"]] == [24,0]
        assert len(demo.api("flows",session=owner)["jobs"]) == 1
        demo.api("disable",dict(name="stock_live"),owner)
        assert (await client.call_tool("flow_stock", {"requestId":"demo-1"})).isError
        print("PASS workflow MCP submit, poll, idempotency and upstream disable")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ, BEAR_FLOWS="1", BEAR_DATA=tmp, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport())
        children = []
        try:
            for app in ("SimErp", "Studio"):
                children.append(start(app, env))
            asyncio.run(asyncio.wait_for(check(env), timeout=40))
        finally:
            for child in reversed(children):
                stop(child)
