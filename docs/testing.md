# Running the checks

The [verification workflow](../.github/workflows/check.yml) is the reference environment. Use Actions → Verify → Run workflow on a fork for an isolated rerun. Download the evidence artifact for screenshots, OpenAPI, coverage and test results. Hosted performance varies between runs.

## Fast feedback

From the repository root, with JDK 21, Maven 3.9 and Node 24 installed, run

```sh
mvn clean verify jacoco:report
npm ci --prefix web
npm test --prefix web
npm run build --prefix web
npm audit --prefix web --omit=dev
```

The Maven command alone reports only unit coverage. CI also attaches the JaCoCo agent to both containers, stops the JVMs gracefully and combines all three execution streams before regenerating the report.

## Exercise the full stack

Use a **fresh disposable clone** with unused ports, Docker Compose, Node and Python 3.11+. The tests create users, change inventory, inject failures and stop and start Redis. Do not point them at a shared instance. They rely on the initial data and must run in the order below. Stop any other OrderFlow stack first.

PowerShell example using a separate Compose project name for isolated volumes

```powershell
$env:COMPOSE_PROJECT_NAME = "orderflowtest" + (Get-Random)
node init.mjs
docker compose --profile metrics up -d --build
python -m venv .venv
.\.venv\Scripts\python -m pip install requests playwright
.\.venv\Scripts\python -m playwright install chromium
New-Item -ItemType Directory evidence
$env:ADMIN_KEY = (Get-Content .env | Where-Object { $_ -like 'ADMIN_KEY=*' }) -replace '^ADMIN_KEY=', ''
$env:CUSTOMER_KEY = (Get-Content .env | Where-Object { $_ -like 'CUSTOMER_KEY=*' }) -replace '^CUSTOMER_KEY=', ''
Invoke-RestMethod http://localhost:8080/actuator/health
```

When health is UP, run each script and check its exit code before proceeding.

```powershell
.\.venv\Scripts\python tests/browser.py
.\.venv\Scripts\python tests/commerce.py
docker compose --profile metrics down
```

Inspect `evidence/results.json` and the PNGs. The local example omits coverage instrumentation and the hosted runner's resource sampler. Closing the PowerShell window clears its environment variables. The test volumes persist until removed. Use a new clone and project name for another fresh run.
