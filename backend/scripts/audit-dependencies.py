"""Audit Maven runtime coordinates through OSV; never reads application configuration."""
import argparse
import concurrent.futures
import json
import re
from pathlib import Path
from urllib.request import Request, urlopen


def request(path, payload=None):
    data = None if payload is None else json.dumps(payload).encode()
    query = Request("https://api.osv.dev/v1/" + path, data=data,
                    headers={"Content-Type": "application/json", "User-Agent": "SmartTracker-dependency-audit"})
    with urlopen(query, timeout=30) as response:
        return json.load(response)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--inventory", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--fail-high", action="store_true")
    options = parser.parse_args()
    ansi = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]")
    queries = []
    for line in options.inventory.read_text(encoding="utf-8").splitlines():
        parts = ansi.sub("", line).strip().split(" -- ", 1)[0].split(":")
        if len(parts) >= 5 and parts[-1] in {"compile", "runtime"}:
            queries.append({"package": {"ecosystem": "Maven", "name": parts[0] + ":" + parts[1]}, "version": parts[-2]})
    if not queries:
        raise RuntimeError("Empty dependency inventory; audit cannot pass")
    results = request("querybatch", {"queries": queries})["results"]
    if len(results) != len(queries):
        raise RuntimeError("Incomplete vulnerability response")
    for query, result in zip(queries, results):
        while result.get("next_page_token"):
            page = request("querybatch", {"queries": [{**query, "page_token": result["next_page_token"]}]})["results"][0]
            result.setdefault("vulns", []).extend(page.get("vulns", []))
            result["next_page_token"] = page.get("next_page_token")
    identifiers = sorted({item["id"] for result in results for item in result.get("vulns", [])})

    def detail(identifier):
        if not re.fullmatch(r"[A-Za-z0-9_.-]+", identifier):
            raise ValueError("Invalid vulnerability identifier")
        return identifier, request("vulns/" + identifier)

    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as workers:
        records = dict(workers.map(detail, identifiers))
    findings = []
    for query, result in zip(queries, results):
        for item in result.get("vulns", []):
            record = records[item["id"]]
            if record.get("withdrawn"):
                continue
            findings.append({"package": query["package"]["name"], "version": query["version"], "id": item["id"],
                             "severity": record.get("database_specific", {}).get("severity", "UNKNOWN"),
                             "summary": record.get("summary", "")})
    report = {"runtimeDependencies": len(queries), "findings": findings, "source": "https://api.osv.dev/v1/querybatch"}
    options.output.parent.mkdir(parents=True, exist_ok=True)
    options.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    blocked = [item for item in findings if item["severity"] in {"HIGH", "CRITICAL", "UNKNOWN"}]
    print(json.dumps({"runtimeDependencies": len(queries), "advisoryMatches": len(findings), "blockingMatches": len(blocked)}))
    return 1 if options.fail_high and blocked else 0


if __name__ == "__main__":
    raise SystemExit(main())
