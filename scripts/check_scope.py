"""Guard module PRs. Git paths are compared to the merge base; no files are changed."""
import argparse
import subprocess
import sys

SCOPES = {
    name: (f"src/main/java/dev/bearmcp/tools/{name}/",
           f"src/test/java/dev/bearmcp/tools/{name}/")
    for name in ("inventory", "analytics", "cod")
}
SCOPES.update({
    "ui": ("src/main/resources/lab/", "scripts/ui/"),
    "lab": ("src/main/java/dev/bearmcp/lab/", "src/test/java/dev/bearmcp/lab/"),
    "skill": ("skills/weekly-review/",),
})


def git(*args):
    return subprocess.check_output(["git", *args]).decode("utf-8", "surrogateescape")


def changed(base, head=None):
    start = git("merge-base", base, head or "HEAD").strip()
    endpoints = [start, head] if head else [start]
    names = set(git("diff", "--name-only", "-z", "--no-renames", *endpoints, "--").split("\0"))
    if not head:
        names.update(git("ls-files", "-z", "--others", "--exclude-standard").split("\0"))
        names.update(git("diff", "--cached", "--name-only", "-z", "--no-renames", start).split("\0"))
    return names - {""}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("scope", choices=sorted(SCOPES))
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("--head", help="Check two commits only. Default includes local files.")
    args = parser.parse_args()
    names = changed(args.base, args.head)
    forbidden = sorted(p for p in names if not p.startswith(SCOPES[args.scope]))
    if forbidden:
        for p in forbidden:
            print(f"OUT OF SCOPE [{args.scope}] {p}", file=sys.stderr)
        return 1
    print(f"OK [{args.scope}] {len(names)} paths checked")
    return 0


if __name__ == "__main__":
    sys.exit(main())
