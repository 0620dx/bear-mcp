"""Optional independent MCP Python SDK acceptance. Does not need Codex or model credentials."""
import asyncio
import os
import tempfile
from mcp import ClientSession, StdioServerParameters
from mcp.client.stdio import stdio_client
from studio import LIB, start, stop
from team import Demo
from test_release import freeport
from versions import NAME, seed


async def check(env):
    demo = Demo(env)
    seed(demo)
    owner, lin = demo.login("owner"), demo.login("lin")
    ticket = demo.api("client", dict(only=NAME), lin)["ticket"]
    server = StdioServerParameters(command="java",
        args=["-Dfile.encoding=UTF-8", "-cp", str(LIB / "*"), "dev.bearmcp.release.LiveStdio"],
        env={"BEAR_TOOL_TICKET":ticket, "BEAR_STUDIO_PORT":env["BEAR_STUDIO_PORT"]})
    args = dict(site="SA", sku="B-100")
    catalog = demo.api("catalog", session=owner)
    tool = catalog["tools"][NAME]
    tool.pop("status")
    tool["source"] = "/inventory/v2"
    tool["fields"]["sellable"] = "units"
    revision = catalog["tracks"][NAME]["revision"]

    def move(action, **data):
        nonlocal revision
        body = dict(action=action, name=NAME, revision=revision, **data)
        revision = demo.api("lifecycle", body, owner)["track"]["revision"]

    async with stdio_client(server) as (read, write), ClientSession(read, write) as client:
        await client.initialize()

        async def expect(key):
            assert [t.name for t in (await client.list_tools()).tools] == [NAME]
            result = await client.call_tool(NAME, args)
            assert not result.isError and result.structuredContent["data"][key] == 24
            print("SDK:", NAME, key, 24)

        await expect("available")
        move("stage", tool=tool)
        move("test")
        move("pilot", user="lin")
        await expect("units")
        move("release")
        await expect("units")
        move("rollback", version=1)
        await expect("available")
        tool["fields"]["sellable"] = "available"
        move("stage", tool=tool)
        move("test")
        move("release")
        demo.api("fixture", dict(quantity=24, retired=True, revoked=[], slow=False), erp=True)
        await expect("available")
        demo.api("disable", dict(name=NAME), owner)
        assert (await client.call_tool(NAME, args)).isError
    print("PASS independent MCP SDK session")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ, BEAR_DATA=tmp, BEAR_STUDIO_PORT=freeport(), BEAR_ERP_PORT=freeport())
        children = []
        try:
            for app in ("SimErp", "Studio"):
                children.append(start(app, env))
            asyncio.run(asyncio.wait_for(check(env), timeout=45))
        finally:
            for child in reversed(children):
                stop(child)
