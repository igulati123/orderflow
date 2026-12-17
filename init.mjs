import { randomBytes } from "node:crypto";
import { writeFileSync } from "node:fs";
writeFileSync(
  ".env",
  ["DB_KEY", "MQ_KEY", "JWT_KEY", "ADMIN_KEY", "CUSTOMER_KEY"]
    .map((key) => key + "=" + randomBytes(32).toString("base64"))
    .join("\n") + "\n",
  { flag: "wx", mode: 0o600 },
);
