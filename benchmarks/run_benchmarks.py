import argparse
import json
import re
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor

BASE_URL = "http://localhost:3000"
BENCH_USER = "bench-user"
SEED_ROWS = 50000

EXPENSE_DB = ("spendlens-expense-db", "expense_db")
BUDGET_DB = ("spendlens-budget-db", "budget_db")
DEBT_DB = ("spendlens-debt-db", "debt_db")

LOG_LINES = []


def out(line=""):
    print(line, flush=True)
    LOG_LINES.append(line)


def header(title):
    out()
    out("=" * 72)
    out(title)
    out("=" * 72)


def http(method, path, body=None, headers=None, timeout=30):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(BASE_URL + path, data=data, method=method)
    req.add_header("Accept", "application/json")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    for key, value in (headers or {}).items():
        req.add_header(key, value)
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read()
            status = resp.status
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
    except urllib.error.HTTPError as err:
        raw = err.read()
        status = err.code
        resp_headers = {k.lower(): v for k, v in err.headers.items()}
    elapsed_ms = (time.perf_counter() - started) * 1000
    text = raw.decode("utf-8", errors="replace")
    try:
        payload = json.loads(text) if text else None
    except ValueError:
        payload = text
    return status, resp_headers, payload, elapsed_ms


def psql(container_db, sql):
    container, db = container_db
    result = subprocess.run(
        ["docker", "exec", "-i", container, "psql", "-U", "spendlens", "-d", db,
         "-v", "ON_ERROR_STOP=1", "-At", "-q"],
        input=sql, capture_output=True, text=True, encoding="utf-8",
    )
    if result.returncode != 0:
        raise RuntimeError(f"psql failed on {container}: {result.stderr.strip()}")
    return result.stdout.strip()


def docker(*args):
    result = subprocess.run(["docker", *args], capture_output=True, text=True)
    return result.returncode, (result.stdout + result.stderr).strip()


def as_float(value):
    try:
        return float(value)
    except (TypeError, ValueError):
        return float("nan")


def seed_expenses():
    header(f"1. Seed {SEED_ROWS:,} rows into expense-db (partitioned by month)")
    sql = f"""
DELETE FROM expenses WHERE description = 'benchmark-seed';
INSERT INTO expenses (user_id, amount, currency, category, merchant, description, created_at)
SELECT
    CASE WHEN g % 10 = 0 THEN '{BENCH_USER}' ELSE 'load-user-' || (g % 500) END,
    round((50 + random() * 15000)::numeric, 2),
    'KZT',
    (ARRAY['FOOD','TRANSPORT','SHOPPING','ENTERTAINMENT','SUBSCRIPTION','OTHER'])[1 + (g % 6)],
    (ARRAY['Magnum','Small','Yandex Go','Kaspi','Spotify','Kino.kz','Chocofood','Wolt'])[1 + (g % 8)],
    'benchmark-seed',
    TIMESTAMPTZ '2026-10-01 00:00:00+00'
        + ((g % 78) || ' days')::interval
        + ((g * 37 % 86400) || ' seconds')::interval
FROM generate_series(1, {SEED_ROWS}) AS g;
ANALYZE expenses;
"""
    started = time.perf_counter()
    psql(EXPENSE_DB, sql)
    elapsed = time.perf_counter() - started
    rows = psql(EXPENSE_DB, """
SELECT tableoid::regclass::text, count(*) FROM expenses
WHERE description = 'benchmark-seed' GROUP BY 1 ORDER BY 1;
""")
    out(f"Seeded in {elapsed:.2f}s. Rows per partition:")
    for line in rows.splitlines():
        part, count = line.split("|")
        out(f"  {part:<20} {int(count):>8,}")


def partition_pruning():
    header("2. Partition pruning + index scan: EXPLAIN (ANALYZE, BUFFERS)")
    query = f"""
SELECT id, amount, merchant, created_at FROM expenses
WHERE user_id = '{BENCH_USER}' AND category = 'FOOD'
  AND created_at >= '2026-12-01 00:00:00+00' AND created_at < '2027-01-01 00:00:00+00'
ORDER BY created_at DESC
"""
    out(query.strip())
    out()
    plan = psql(EXPENSE_DB, "EXPLAIN (ANALYZE, BUFFERS) " + query + ";")
    for line in plan.splitlines():
        out("  " + line)
    scanned = sorted(set(re.findall(r"\bon (expenses_(?:\d{4}_\d{2}|default))\b", plan)))
    exec_ms = None
    for line in plan.splitlines():
        if "Execution Time" in line:
            exec_ms = as_float(line.split(":")[1].strip().split()[0])
    out()
    out(f"Partitions scanned : {', '.join(scanned) or 'n/a'}")
    out(f"Execution time     : {exec_ms} ms")
    ok = scanned == ["expenses_2026_12"] and exec_ms is not None and exec_ms < 10
    out(f"RESULT             : {'PASS' if ok else 'CHECK'} (expected only expenses_2026_12 and < 10 ms)")


def lost_update_test():
    header("3. Concurrency: 10 parallel repayments on one debt (lost update protection)")
    friend = f"FriendTest-{uuid.uuid4().hex[:6]}"
    status, _, debt, _ = http("POST", "/api/v1/debts", {
        "userId": BENCH_USER, "friendName": friend, "amount": 10000.00, "currency": "KZT",
        "note": "benchmark concurrency test",
    })
    out(f"Created debt {BENCH_USER} -> {friend}: 10000.00 KZT (HTTP {status})")
    if status >= 300:
        out(f"RESULT: FAIL, could not create debt: {debt}")
        return

    def repay(i):
        return http("POST", "/api/v1/repayments", {
            "userId": BENCH_USER, "friendName": friend, "amount": 1000.00, "note": f"parallel-{i}",
        })[0]

    started = time.perf_counter()
    with ThreadPoolExecutor(max_workers=10) as pool:
        statuses = list(pool.map(repay, range(10)))
    elapsed = (time.perf_counter() - started) * 1000
    out(f"10 x POST /api/v1/repayments (1000.00 each) in {elapsed:.0f} ms, statuses: {statuses}")

    _, _, debts, _ = http("GET", f"/api/v1/debts/{BENCH_USER}")
    row = next((d for d in debts or [] if d.get("friendName") == friend), None)
    if row is None:
        out("RESULT: FAIL, debt not found after repayments")
        return
    remaining = as_float(row.get("remainingBalance"))
    repaid = as_float(row.get("totalRepaid"))
    out(f"remainingBalance = {remaining:.2f}, totalRepaid = {repaid:.2f}, "
        f"status = {row.get('status')}, version = {row.get('version')}")
    ok = abs(remaining) < 0.001 and abs(repaid - 10000.0) < 0.001
    out(f"RESULT: {'PASS' if ok else 'FAIL'} (expected remainingBalance 0.00 and totalRepaid 10000.00)")


def idempotency_test():
    header("4. HTTP idempotency: 5 identical POST /api/v1/expenses with one Idempotency-Key")
    key = str(uuid.uuid4())
    body = {
        "userId": BENCH_USER, "amount": 4321.00, "currency": "KZT", "category": "FOOD",
        "merchant": "Idempotency Cafe", "description": "idempotency benchmark",
    }
    results = [http("POST", "/api/v1/expenses", body, {"Idempotency-Key": key}) for _ in range(5)]
    ids = []
    for i, (status, headers, payload, ms) in enumerate(results, 1):
        replayed = headers.get("x-idempotency-replayed", "-")
        exp_id = payload.get("id") if isinstance(payload, dict) else None
        ids.append(exp_id)
        out(f"  request {i}: HTTP {status}, X-Idempotency-Replayed={replayed}, id={exp_id}, {ms:.1f} ms")
    created = psql(EXPENSE_DB, "SELECT count(*) FROM expenses WHERE merchant = 'Idempotency Cafe' "
                               f"AND description = 'idempotency benchmark' AND id = {int(ids[0] or 0)};")
    replays = sum(1 for r in results[1:] if r[1].get("x-idempotency-replayed") == "true")
    ok = len(set(ids)) == 1 and ids[0] is not None and replays == 4 and created == "1"
    out(f"Distinct ids: {len(set(ids))}, rows in DB for that id: {created}, replayed responses: {replays}/4")
    out(f"RESULT: {'PASS' if ok else 'FAIL'}")


def cache_lb_test():
    header("5. Redis cache + Nginx load balancing: 20 x GET /api/v1/budgets/bench-user/stats")
    hits, misses, instances = [], [], {}
    for _ in range(20):
        status, headers, _, ms = http("GET", f"/api/v1/budgets/{BENCH_USER}/stats")
        cache = headers.get("x-cache", "?")
        inst = headers.get("x-instance-id", "?")
        instances[inst] = instances.get(inst, 0) + 1
        (hits if cache == "HIT" else misses).append(ms)
    avg = lambda xs: statistics.mean(xs) if xs else float("nan")
    out(f"MISS: {len(misses):>2} requests, avg latency {avg(misses):7.2f} ms")
    out(f"HIT : {len(hits):>2} requests, avg latency {avg(hits):7.2f} ms")
    if hits and misses:
        out(f"Cache speed-up: {avg(misses) / avg(hits):.1f}x")
    out("Distribution by X-Instance-Id: " + ", ".join(f"{k}={v}" for k, v in sorted(instances.items())))
    ok = len(hits) > 0 and len([k for k in instances if k.startswith("budget-")]) == 2
    out(f"RESULT: {'PASS' if ok else 'CHECK'} (expected HITs and traffic on both budget-1 and budget-2)")


def encoding_test():
    header("6. Encoding: JSON vs Protobuf")
    status, _, data, _ = http("GET", f"/api/v1/expenses/{BENCH_USER}/encoding-benchmark", timeout=120)
    if status != 200 or not isinstance(data, dict):
        out(f"RESULT: FAIL (HTTP {status}): {data}")
        return
    saved = data["jsonBytes"] - data["protobufBytes"]
    out(f"Records             : {data['recordCount']:,}")
    out(f"JSON bytes          : {data['jsonBytes']:,}")
    out(f"Protobuf bytes      : {data['protobufBytes']:,}")
    out(f"Saved               : {saved:,} bytes ({data['compressionRatioPercent']:.1f}% smaller)")
    out(f"JSON serialize      : {data['jsonSerializeMs']:.2f} ms")
    out(f"Protobuf serialize  : {data['protobufSerializeMs']:.2f} ms")
    out(f"RESULT: {'PASS' if saved > 0 else 'CHECK'}")


def processed_count(container_db):
    return int(psql(container_db, "SELECT count(*) FROM processed_events;") or 0)


def chaos_test():
    header("7. Chaos: stop kafka-2, keep writing with 2 of 3 KRaft brokers")
    budget_before = processed_count(BUDGET_DB)
    debt_before = processed_count(DEBT_DB)
    code, msg = docker("stop", "spendlens-kafka-2")
    out(f"docker stop spendlens-kafka-2 -> {'ok' if code == 0 else msg}")
    try:
        time.sleep(3)
        friend = f"ChaosFriend-{uuid.uuid4().hex[:6]}"
        status, headers, payload, ms = http("POST", "/api/v1/expenses", {
            "userId": BENCH_USER, "amount": 3000.00, "currency": "KZT", "category": "FOOD",
            "merchant": "Chaos Diner", "description": "chaos benchmark", "sharedWith": [friend],
        }, {"Idempotency-Key": str(uuid.uuid4())})
        out(f"POST /api/v1/expenses with 1 broker down -> HTTP {status} in {ms:.0f} ms")

        started = time.perf_counter()
        budget_ok = debt_ok = False
        budget_at = debt_at = None
        while time.perf_counter() - started < 30 and not (budget_ok and debt_ok):
            if not budget_ok and processed_count(BUDGET_DB) > budget_before:
                budget_ok, budget_at = True, time.perf_counter() - started
            if not debt_ok and processed_count(DEBT_DB) > debt_before:
                debt_ok, debt_at = True, time.perf_counter() - started
            if not (budget_ok and debt_ok):
                time.sleep(0.25)
        fmt = lambda ok, at: f"received after {at:.2f}s" if ok else "NOT received within 30s"
        out(f"budget-db processed_events: {fmt(budget_ok, budget_at)}")
        out(f"debt-db   processed_events: {fmt(debt_ok, debt_at)}")
        _, _, debts, _ = http("GET", f"/api/v1/debts/{BENCH_USER}")
        row = next((d for d in debts or [] if d.get("friendName") == friend), None)
        if row:
            out(f"debt-service created {friend}: remainingBalance={row.get('remainingBalance')}")
        within5 = budget_ok and debt_ok and max(budget_at, debt_at) <= 5
        out(f"RESULT: {'PASS' if within5 else ('PASS (slower than 5s)' if budget_ok and debt_ok else 'FAIL')}")
    finally:
        code, msg = docker("start", "spendlens-kafka-2")
        out(f"docker start spendlens-kafka-2 -> {'ok' if code == 0 else msg}")


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description="SpendLens data-intensive benchmarks")
    parser.add_argument("--chaos", action="store_true", help="also stop kafka-2 and test KRaft failover")
    parser.add_argument("--skip-seed", action="store_true", help="reuse previously seeded rows")
    parser.add_argument("--output", default="benchmarks/last_run.txt", help="file to save the report to")
    parser.add_argument("--update-readme", action="store_true", help="write the report into README.md")
    args = parser.parse_args()

    out(f"SpendLens benchmarks against {BASE_URL} at {time.strftime('%Y-%m-%d %H:%M:%S')}")
    steps = [partition_pruning, lost_update_test, idempotency_test, cache_lb_test, encoding_test]
    if not args.skip_seed:
        steps.insert(0, seed_expenses)
    if args.chaos:
        steps.append(chaos_test)
    for step in steps:
        try:
            step()
        except Exception as exc:
            out(f"RESULT: ERROR in {step.__name__}: {exc}")

    with open(args.output, "w", encoding="utf-8") as fh:
        fh.write("\n".join(LOG_LINES) + "\n")
    out()
    out(f"Report saved to {args.output}")
    if args.update_readme:
        update_readme("\n".join(LOG_LINES))


def update_readme(report, path="README.md"):
    with open(path, encoding="utf-8") as fh:
        text = fh.read()
    pattern = re.compile(r"(Output of `python benchmarks/run_benchmarks.py --chaos`:\n\n```text\n).*?(\n```)", re.S)
    if not pattern.search(text):
        print("README.md results block not found, nothing updated")
        return
    text = pattern.sub(lambda m: m.group(1) + report.strip() + m.group(2), text, count=1)
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(text)
    print("README.md results block updated")


if __name__ == "__main__":
    main()
