"""One-shot health check for the Autonomous SWE Agent.

Run it any time you want to know what is working and what is not:

    python health_check.py

Each layer is checked independently and prints PASS / WARN / FAIL / SKIP, so a
problem points at one component rather than "the app is broken".

Only needs the Python standard library -- the project itself is Java.
"""

import json
import os
import shutil
import socket
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).parent
BACKEND = ROOT / "backend-java"
FRONTEND = ROOT / "frontend"

PASS, FAIL, WARN, SKIP = "PASS", "FAIL", "WARN", "SKIP"
results = []

BACKEND_PORT = int(os.getenv("BACKEND_PORT", "8000"))
FRONTEND_PORT = int(os.getenv("FRONTEND_PORT", "3000"))


def record(name, status, detail=""):
    results.append((name, status, detail))
    icon = {PASS: "[ OK ]", FAIL: "[FAIL]", WARN: "[WARN]", SKIP: "[SKIP]"}[status]
    print(f"  {icon} {name}" + (f" - {detail}" if detail else ""))


def section(title):
    print(f"\n{title}\n{'-' * len(title)}")


def port_open(port, host="127.0.0.1"):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.settimeout(1.5)
        return sock.connect_ex((host, port)) == 0


def http_json(url, timeout=20):
    with urllib.request.urlopen(url, timeout=timeout) as response:
        return response.status, json.loads(response.read().decode())


def run(cmd, cwd=None, timeout=900):
    return subprocess.run(cmd, cwd=cwd, capture_output=True, text=True,
                          timeout=timeout, shell=(os.name == "nt"))


# ------------------------------------------------------------- 1. structure

section("1. Project files")

for label, path in [
    ("Java backend (pom.xml)", BACKEND / "pom.xml"),
    ("Agent graph", BACKEND / "src/main/java/com/sweagent/graph/SweGraph.java"),
    ("Frontend", FRONTEND / "package.json"),
    ("Sample target repo", ROOT / "sample-target-repo/src/auth/jwt.py"),
]:
    record(label, PASS if path.exists() else FAIL,
           "" if path.exists() else f"missing {path}")

local_config = BACKEND / "src/main/resources/application-local.yml"
if local_config.exists():
    text = local_config.read_text(encoding="utf-8")
    has_key = "api-key:" in text and len(
        text.split("api-key:")[1].split("\n")[0].strip(' "\'')) > 10
    record("application-local.yml", PASS if has_key else WARN,
           "Gemini key present" if has_key else "no Gemini key - agents run on mocks")
else:
    record("application-local.yml", WARN,
           "not created - copy the .example and add your keys")

# ------------------------------------------------------------- 2. toolchain

section("2. Toolchain")

java = shutil.which("java")
if java:
    out = run(["java", "-version"])
    version = (out.stderr or out.stdout).splitlines()[0] if (out.stderr or out.stdout) else "?"
    record("java", PASS, version.strip())
else:
    record("java", FAIL, "install JDK 21")

record("maven", PASS if shutil.which("mvn") else FAIL,
       "" if shutil.which("mvn") else "install Apache Maven")

record("node", PASS if shutil.which("node") else FAIL,
       "" if shutil.which("node") else "needed for the frontend")

record("git", PASS if shutil.which("git") else FAIL,
       "" if shutil.which("git") else "branches/commits/PRs need this")

if not shutil.which("docker"):
    record("docker", WARN, "sandbox falls back to an unisolated host subprocess")
else:
    try:
        out = run(["docker", "version", "--format", "{{.Server.Version}}"], timeout=30)
        if out.returncode == 0 and out.stdout.strip():
            record("docker daemon", PASS, f"server {out.stdout.strip()}")
        else:
            record("docker daemon", WARN, "installed but NOT RUNNING - start Docker Desktop")
    except Exception:
        record("docker daemon", WARN, "installed but not responding")

record("redis on :6379", PASS if port_open(6379) else WARN,
       "" if port_open(6379) else "event bus falls back to in-process")

# ----------------------------------------------------------- 3. test suite

section("3. Test suite")

if not shutil.which("mvn"):
    record("mvn test", SKIP, "maven not installed")
else:
    try:
        out = run(["mvn", "-B", "-q", "test"], cwd=BACKEND)
        combined = out.stdout + out.stderr
        summary = [l for l in combined.splitlines()
                   if "Tests run:" in l and "Failures" in l]
        line = summary[-1].strip() if summary else ("passed" if out.returncode == 0 else "see output")
        record("mvn test", PASS if out.returncode == 0 else FAIL, line[:110])
    except subprocess.TimeoutExpired:
        record("mvn test", WARN, "timed out - run it manually")
    except Exception as e:
        record("mvn test", FAIL, str(e)[:110])

# ------------------------------------------------------- 4. running service

section("4. Running services")

if not port_open(BACKEND_PORT):
    record(f"backend on :{BACKEND_PORT}", SKIP, "not running - start it to check the live API")
else:
    record(f"backend on :{BACKEND_PORT}", PASS)
    base = f"http://127.0.0.1:{BACKEND_PORT}"

    try:
        _, root = http_json(f"{base}/")
        record("GET /", PASS, f"impl={root.get('implementation')}")
    except Exception as e:
        record("GET /", FAIL, str(e)[:110])

    try:
        _, s = http_json(f"{base}/api/settings")
        checks = [
            ("reasoning", s.get("llm_mode"), "live"),
            ("sandbox", s.get("effective_sandbox_mode"), "docker"),
            ("github", s.get("github_mode"), "live"),
            ("event bus", s.get("event_bus_backend"), "redis"),
            ("retrieval", s.get("retrieval_backend"), "gemini"),
            ("auth", s.get("auth_mode"), "oauth"),
        ]
        for label, actual, ideal in checks:
            record(label, PASS if actual == ideal else WARN, f"{actual}")

        for warning in s.get("warnings", []):
            print(f"         ! {warning}")
    except Exception as e:
        record("GET /api/settings", FAIL, str(e)[:110])

    for path in ["/api/repos", "/api/runs", "/api/auth/status"]:
        try:
            status, body = http_json(f"{base}{path}")
            count = len(body) if isinstance(body, list) else "object"
            record(f"GET {path}", PASS, f"{status}, {count}")
        except Exception as e:
            record(f"GET {path}", FAIL, str(e)[:110])

record(f"frontend on :{FRONTEND_PORT}",
       PASS if port_open(FRONTEND_PORT) else SKIP,
       "" if port_open(FRONTEND_PORT) else "not running - cd frontend; npm run dev")

# ------------------------------------------------------------------ summary

section("Summary")

counts = {PASS: 0, FAIL: 0, WARN: 0, SKIP: 0}
for _, status, _ in results:
    counts[status] += 1

print(f"  {counts[PASS]} passed, {counts[FAIL]} failed, "
      f"{counts[WARN]} warnings, {counts[SKIP]} skipped")

failures = [(n, d) for n, s, d in results if s == FAIL]
if failures:
    print("\n  BROKEN - these need fixing:")
    for name, detail in failures:
        print(f"    - {name}: {detail}")
else:
    print("\n  Nothing is broken. Warnings are optional upgrades - see CONFIGURATION.md.")

sys.exit(1 if failures else 0)
