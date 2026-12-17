# Verification results

[Reference run](https://github.com/igulati123/orderflow/actions/runs/49994718465) · [Tested commit](https://github.com/igulati123/orderflow/commit/a090bf9a629cc5121e230fd4dea456a2f0182055) · [Reproduce](testing.md) · [Raw measurements](results/results.json)

The API, worker, monitoring, databases and Python clients shared one GitHub-hosted Linux runner with four logical CPUs (AMD EPYC 9V74) and 15 GiB RAM. Both JVMs ran with JaCoCo enabled. See [host and software versions](results/environment.txt), [container samples](results/resources.txt) and [workflow](../.github/workflows/check.yml). These are synthetic measurements on a single host.

## Correctness under contention

| Check | Observed | Method and evidence |
| --- | --- | --- |
| Last 10 units | 10 paid, 90 stock conflicts, 0 left, 0 oversold | [100 independently authenticated buyers](../tests/commerce.py), one unit each, common start barrier, HTTP outcomes and SQL reconciliation |
| Checkout p95 | 248.45 ms | All 100 POSTs, including 409 responses |
| Asynchronous payment | 10/10 paid, p50 226.33 ms, p95 244.63 ms | [Database timestamps](results/results.json) from order transaction start to payment transaction start, including lock waits before order creation. With ten samples p95 equals the maximum. |
| Request retries and duplicate events | 12 submissions, one order, one unit deducted, one payment, one skipped delivery | Same customer and key, duplicate sends, payment row count and worker counters |
| Rollback | First item unchanged and both cart rows retained | Multi-item cart with an unavailable second item |
| Failure and cancellation | Declined, delayed then cancelled, and dead-lettered then cancelled orders returned stock | Compare stock before and after each scenario |
| Recovery | One transient failure recovered. Three exhausted attempts produced one dead letter. | Four injected errors on the worker counter and broker queue inspection |
| Redis outage | Catalog readable and purchase paid with one unit deducted | Stop the Redis container, execute API calls, restart in a finally block |
| Access and state rules | Anonymous request 401, customer admin access 403, other buyer's order 404, invalid fulfillment 409 | [HTTP assertions](../tests/commerce.py) |
| Backend coverage | 306/312 lines (98.1%), 87/104 branches (83.7%) | [Merged JaCoCo counts](results/jacoco.csv) for unit, API and worker execution. Includes load traffic. |
| API container | Highest sampled CPU 315.81%, memory 466.2 MiB | [Docker stats](results/resources.txt), one logical CPU equals 100%. Samples can miss peaks. |

Payment timing overlaps checkout timing. Adding the percentiles would double count part of the wait. The run also checked the customer and admin flows in [Chromium](../tests/browser.py).

## Catalog reads

Each client repeatedly requested the first page of six products from a nine-product catalog with its own HTTP session. One warm-up request preceded each five-second window. The client waited for each response before issuing the next request. Durations include the final outstanding requests. Throughput includes JSON parsing time. Percentiles use nearest rank in milliseconds.

| Clients | Path | Seconds | Requests | Requests/s | p50 | p95 | p99 | Errors |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 10 | Redis enabled | 5.006 | 3924 | 783.9 | 10.35 | 22.45 | 32.67 | 0 |
| 10 | Bypass | 5.003 | 5695 | 1138.3 | 7.67 | 18.8 | 26.89 | 0 |
| 50 | Bypass | 5.026 | 6577 | 1308.5 | 32.08 | 90.87 | 124.46 | 0 |
| 50 | Redis enabled | 5.018 | 6423 | 1280 | 32.07 | 93.07 | 134.97 | 0 |
| 100 | Redis enabled | 5.041 | 6095 | 1209.1 | 66.65 | 206.38 | 296.49 | 0 |
| 100 | Bypass | 5.042 | 6197 | 1229 | 66.33 | 197.61 | 282.62 | 0 |
| 200 | Bypass | 5.089 | 5951 | 1169.4 | 133.05 | 432.01 | 639.77 | 0 |
| 200 | Redis enabled | 5.089 | 5967 | 1172.4 | 131.76 | 438.34 | 646.32 | 0 |

**46,829 catalog responses, zero observed errors.** The bypass path had lower p95 latency at every tested level. Two Redis reads can cost more than a small local SQL query. Cache-enabled windows include any misses. This experiment does not establish a cache speedup. A larger dataset, repeated randomized windows, separate load generator and direct hit-rate measurement would better isolate the cost.

At 200 clients, throughput stayed close to the 100-client result while p95 more than doubled. Shared CPU, the Python client, connection pooling and JVM warm-up all affect these figures. No sustained production capacity or service level follows from this test.

![Grafana during verification](results/metrics.png)
