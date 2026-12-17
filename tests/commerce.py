"""Run against a fresh, disposable OrderFlow Compose stack only."""
import concurrent.futures as futures
import json
import math
import os
from pathlib import Path
import secrets
import subprocess
import threading
import time
import uuid

import requests
from playwright.sync_api import sync_playwright

base = "http://127.0.0.1:8080/api/"
clock = time.perf_counter
results = {"commit": os.getenv("GITHUB_SHA"), "catalog": []}


def command(*args):
    return subprocess.check_output(args, text=True).strip()


def sql(query):
    return command("docker", "compose", "exec", "-T", "db", "psql", "-U", "shop",
                   "-Atc", query)


def call(path, token="", verb="GET", body=None, expected=200, key=None):
    headers = {"Authorization": "Bearer " + token} if token else {}
    if key:
        headers["Idempotency-Key"] = key
    r = requests.request(verb, base + path, headers=headers, json=body, timeout=25)
    assert r.status_code == expected, (path, expected, r.status_code, r.text[:200])
    if r.content and expected == 200:
        return r.json()


def customer(_):
    credentials = dict(email=uuid.uuid4().hex+"@shop.test", password=secrets.token_hex(12))
    call("register", verb="POST", body=credentials)
    return call("login", verb="POST", body=credentials)["token"]


def place(token, mode="SUCCESS", expected=200, key=None):
    return call("orders?mode="+mode, token, "POST", expected=expected, key=key or str(uuid.uuid4()))


def wait_for(predicate):
    start = clock()
    while not predicate():
        assert clock()-start < 35, "event did not complete"
        time.sleep(.2)
    return round((clock()-start)*1000)


def set_cart(token, product, qty=1):
    call(f"cart/{product}?qty={qty}", token, "PUT")


def percentile(numbers, p):
    return round(sorted(numbers)[math.ceil(len(numbers)*p)-1], 2)


def traffic(users, bypass):
    path = base + "products?bypass=" + str(bypass).lower()
    requests.get(path, timeout=10).raise_for_status()
    ready = threading.Barrier(users+1, timeout=30)

    def browse(_):
        timings = []
        errors = 0
        with requests.Session() as client:
            ready.wait()
            while clock() < deadline[0]:
                start = clock()
                try:
                    r = client.get(path, timeout=10)
                    if r.status_code != 200 or not r.json()["items"]:
                        errors += 1
                except (requests.RequestException, ValueError):
                    errors += 1
                timings.append((clock()-start)*1000)
        return timings, errors

    deadline = [0]
    with futures.ThreadPoolExecutor(users) as pool:
        tasks = [pool.submit(browse, n) for n in range(users)]
        while ready.n_waiting != users:
            assert not ready.broken
            time.sleep(.01)
        start = clock()
        deadline[0] = start+5
        ready.wait()
        samples = [task.result() for task in tasks]
        duration = clock()-start
    values = [x for times, _ in samples for x in times]
    errors = sum(count for _, count in samples)
    row = dict(users=users, bypass=bypass, seconds=round(duration, 3), requests=len(values),
               rps=round(len(values)/duration, 1), errors=errors, error_pct=round(errors*100/len(values), 3),
               p50=percentile(values, .5), p95=percentile(values, .95), p99=percentile(values, .99))
    results["catalog"].append(row)
    print(row, flush=True)


admin = call("login", verb="POST", body=dict(email="admin@shop.test", password=os.environ["ADMIN_KEY"]))["token"]
call("cart", expected=401)
call("register", verb="POST", body=dict(email="bad", password="tiny"), expected=400)
call("login", verb="POST", body=dict(email="admin@shop.test", password="incorrect-demo"), expected=401)
call("products?sort=low&page=1")
call("products?sort=high&q=lamp&category=Desk")
call("products?sort=other", expected=400)
call("products/9999999", expected=404)
call("products")
item = dict(name="Race kit", description="Controlled inventory test", category="Test", stock=10, cents=999)
sku = call("admin/products", admin, "POST", item)
assert call("products")["items"][0]["id"] == sku
call(f"admin/products/{sku}?expectedStock=11", admin, "PUT", item, 409)
with futures.ThreadPoolExecutor(10) as pool:
    buyers = list(pool.map(customer, range(100)))
    list(pool.map(lambda token: set_cart(token, sku), buyers))

gate = threading.Barrier(100, timeout=30)


def compete(token):
    gate.wait()
    start = clock()
    r = requests.post(base+"orders?mode=SUCCESS", timeout=25, headers={
        "Authorization": "Bearer "+token, "Idempotency-Key": str(uuid.uuid4())})
    if r.status_code == 409:
        assert "Insufficient stock" in r.text, r.text
    else:
        assert r.status_code == 200, r.text
    return token, r.json() if r.ok else None, (clock()-start)*1000


with futures.ThreadPoolExecutor(100) as pool:
    attempts = list(pool.map(compete, buyers))
wins = [(token, oid) for token, oid, _ in attempts if oid]
assert len(wins) == len(set(oid for _, oid in wins)) == 10
u, purchase = wins[0]
other = wins[1][0]
call("admin/orders", u, expected=403)
call(f"orders/{purchase}", other, expected=404)
call(f"orders/{purchase}/cancel", other, "POST", expected=409)
delay = wait_for(lambda: sql(f"select count(*) from orders join lines on purchase=id where product={sku} and status='PAID'") == "10")
assert call(f"products/{sku}")["stock"] == 0
assert sql(f"select sum(qty) from lines where product={sku}") == "10"
results["race"] = dict(buyers=100, paid=10, stock_conflicts=90, remaining=0,
                       p95_ms=percentile([ms for _, _, ms in attempts], .95), drain_ms=delay)
print(results["race"], flush=True)
latencies = sql(f"""select extract(epoch from (processed-created))*1000
                    from payments join orders on purchase=id
                    join lines using(purchase) where product={sku} and paid""")
elapsed = [float(x) for x in latencies.splitlines()]
assert len(elapsed) == 10
results["async_ms"] = dict(samples=elapsed, p50=percentile(elapsed,.5),
                           p95=percentile(elapsed,.95), failed=10-len(elapsed))
call(f"admin/orders/{purchase}?status=DELIVERED", admin, "POST", expected=409)
call(f"orders/{purchase}/cancel", u, "POST", expected=409)
place(u, expected=409)
set_cart(u, 1, 2)
assert call("cart", u)["total"] == 29800
set_cart(u, 1, 0)
assert call("cart", u)["total"] == 0
call("cart/1?qty=-1", u, "PUT", expected=400)
call(f"cart/{sku}?qty=1", u, "PUT", expected=409)

# A loser still has the sold-out SKU. The first line must roll back too.
loser = next(t for t, oid, _ in attempts if not oid)
set_cart(loser, 1)
before = call("products/1")["stock"]
place(loser, expected=409)
assert call("products/1")["stock"] == before and len(call("cart", loser)["items"]) == 2

set_cart(u, 1)
key = str(uuid.uuid4())
with futures.ThreadPoolExecutor(12) as pool:
    ids = list(pool.map(lambda _: place(u, "DUPLICATE", key=key), range(12)))
assert len(set(ids)) == 1
place(u, "FAIL", 409, key)
wait_for(lambda: call(f"orders/{ids[0]}", u)["status"] == "PAID")
assert sql(f"select count(*) from payments where purchase={ids[0]}") == "1"
assert call("products/1")["stock"] == before-1
results["replay"] = dict(posts=len(ids), orders=len(set(ids)), payments=1, reserved=1)

for mode, status in [("FAIL","FAILED"), ("RETRY","PAID"), ("DELAY","CANCELLED"), ("DEAD","CANCELLED")]:
    before = call("products/1")["stock"]
    set_cart(u, 1)
    oid = place(u, mode)
    if mode == "DEAD":
        def dead_letter():
            queues = command("docker","compose","exec","-T","mq","rabbitmqctl","list_queues","name","messages")
            return any(line.split() == ["payments.dead","1"] for line in queues.splitlines())
        wait_for(dead_letter)
    if status == "CANCELLED":
        assert call("products/1")["stock"] == before-1
        call(f"orders/{oid}/cancel", u, "POST")
    wait_for(lambda: call(f"orders/{oid}", u)["status"] == status)
    assert call("products/1")["stock"] == before-int(status=="PAID")
    results[mode] = status

command("docker","compose","stop","redis")
try:
    assert call("products")["items"]
    before = call("products/1")["stock"]
    set_cart(u, 1)
    oid = place(u)
    wait_for(lambda: call(f"orders/{oid}", u)["status"]=="PAID")
    assert call("products/1")["stock"] == before-1
    results["redis_offline"] = "PAID"
finally:
    command("docker","compose","start","redis")

worker_metrics = command("docker","compose","exec","-T","web","wget","-qO-","http://worker:8080/actuator/prometheus")
for metric in ["payment_skipped_total","payment_error_total","payment_completed_total"]:
    results[metric] = float(next(l.split()[1] for l in worker_metrics.splitlines() if l.startswith(metric+" ")))
assert results["payment_skipped_total"] >= 1 and results["payment_error_total"] >= 4
for users in (10,50,100,200):
    for bypass in (False,True) if users in (10,100) else (True,False):
        traffic(users,bypass)

with sync_playwright() as pw:
    browser = pw.chromium.launch()
    page = browser.new_page(viewport={"width":1440,"height":1100})
    page.goto("http://localhost:3000")
    page.get_by_role("button", name="Sign in").click()
    page.get_by_label("Email").fill("admin@shop.test")
    page.get_by_label("Password").fill(os.environ["ADMIN_KEY"])
    page.locator("form button").first.click()
    page.get_by_text("Recent orders").wait_for()
    page.screenshot(path="evidence/admin.png")
    page.goto("http://localhost:3001/d/orderflow/orderflow-operations?orgId=1&kiosk")
    page.get_by_text("Stock conflicts",exact=True).first.wait_for()
    page.wait_for_timeout(4000)
    page.screenshot(path="evidence/metrics.png")
    browser.close()

assert sql("select count(*) from outbox") == "0"
Path("evidence/results.json").write_text(json.dumps(results,indent=2))
