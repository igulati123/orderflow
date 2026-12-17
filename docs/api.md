# HTTP quick reference

Open [Swagger UI](http://localhost:8080/swagger-ui/index.html) or the [OpenAPI definition](http://localhost:8080/v3/api-docs) after startup. The base URL is `http://localhost:8080/api`. The storefront uses the same routes through nginx.

| Method and path | Access | Request |
| --- | --- | --- |
| POST /register, POST /login | Public | JSON email and password, 10 characters minimum, up to 72 bytes for registration |
| GET /products | Public | q, category, sort (new, first, low, high), page (from 0), bypass (benchmark only) |
| GET /products/{id} | Public | Current database values |
| GET /cart | Member | Items and total in cents |
| PUT /cart/{id} | Member | qty sets absolute quantity, 0 removes |
| POST /orders | Member | mode and UUID Idempotency-Key header, returns numeric ID |
| GET /orders | Member | page of up to 20 personal orders |
| GET /orders/{id} | Owner | Status and line snapshots |
| POST /orders/{id}/cancel | Owner | Pending only |
| POST /admin/products | Admin | JSON name, category, description, cents, stock |
| PUT /admin/products/{id} | Admin | Same JSON and expectedStock query parameter |
| GET /admin/orders | Admin | Aggregate counts and paged orders |
| POST /admin/orders/{id} | Admin | status of SHIPPED or DELIVERED |

Use the login response token as a Bearer credential. Expect 400 for invalid input, 401 for missing or expired authentication, 403 for insufficient privileges, 404 for unavailable details and 409 for a state or stock conflict. Security failures can have empty bodies. Use X-Request-ID to correlate a checkout with its worker log.

### Example purchase in PowerShell

From the project directory with a fresh demo cart, run the following. Save the key if a network failure requires resubmission.

```powershell
$base = 'http://localhost:8080/api'
$password = (Get-Content .env | Where-Object { $_ -like 'CUSTOMER_KEY=*' }) -replace '^CUSTOMER_KEY=', ''
$body = @{email='customer@shop.test'; password=$password} | ConvertTo-Json
$login = Invoke-RestMethod "$base/login" -Method Post -ContentType application/json -Body $body
$headers = @{Authorization="Bearer $($login.token)"}
Invoke-RestMethod "$base/cart/1?qty=1" -Method Put -Headers $headers
$headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
$order = Invoke-RestMethod "$base/orders?mode=SUCCESS" -Method Post -Headers $headers
Invoke-RestMethod "$base/orders/$order" -Headers $headers
```

Repeat the GET to see the asynchronous result. Only reuse the same key for the same intended purchase.
