import React, { useState, useEffect, useRef } from "react";
import {
  Headphones,
  Speaker,
  Timer,
  Camera,
  Keyboard,
  Aperture,
  Mic,
  Lamp,
  Box,
  Layers,
  ShoppingBag,
  Search,
  Plus,
  ArrowRight,
} from "lucide-react";

type Product = {
  id: number;
  name: string;
  description: string;
  stock: number;
  cents: number;
  category: string;
};
type Line = Pick<Product, "name" | "cents"> & { product: number; qty: number };
type Receipt = {
  id: number;
  total: number;
  created: string;
  status: string;
  mode: string;
  items: Line[];
};
type Session = { token: string; admin: boolean };
type Cart = { items: Line[]; total: number };
type Page = { items: Product[]; total: number; categories: string[] };
type Overview = { orders: Receipt[]; stats: Record<string, number> };
const icons = [
  Box,
  Headphones,
  Camera,
  Keyboard,
  Speaker,
  Timer,
  Aperture,
  Mic,
  Lamp,
];
export const money = (cents: number) =>
  new Intl.NumberFormat("en-US", { style: "currency", currency: "USD" }).format(
    cents / 100,
  );
export function Artwork({ id }: { id: number }) {
  const Icon = icons[id] || Box;
  return (
    <div className={"art tone" + (id % 4)}>
      <Icon size={92} strokeWidth={1.3} />
    </div>
  );
}
export default function App() {
  const [session, setSession] = useState<Session>();
  const [view, setView] = useState("Shop");
  const [page, setPage] = useState(0),
    [q, search] = useState(""),
    [category, filter] = useState(""),
    [sort, order] = useState("new");
  const [catalog, show] = useState<Page>({
    items: [],
    total: 0,
    categories: [],
  });
  const [product, select] = useState<Product>();
  const [cart, bag] = useState<Cart>({ items: [], total: 0 });
  const [receipt, track] = useState<Receipt>(),
    [history, list] = useState<Receipt[]>([]),
    [admin, overview] = useState<Overview>();
  const [error, warn] = useState(""),
    [busy, wait] = useState(false),
    [loading, load] = useState(false);
  const [mode, pay] = useState("SUCCESS"),
    [refresh, reload] = useState(0);
  const key = useRef("");
  function go(next: string) {
    setView(next);
    setPage(0);
    warn("");
  }
  function signOut() {
    setSession(undefined);
    bag({ items: [], total: 0 });
    track(undefined);
    list([]);
    overview(undefined);
    key.current = "";
    go("Sign in");
  }
  async function api<T>(
    path: string,
    method = "GET",
    body?: unknown,
    id?: string,
  ): Promise<T> {
    const response = await fetch("/api/" + path, {
      method,
      headers: {
        "Content-Type": "application/json",
        ...(session ? { Authorization: "Bearer " + session.token } : {}),
        ...(id ? { "Idempotency-Key": id } : {}),
      },
      body: JSON.stringify(body),
    });
    const text = await response.text();
    if (!response.ok) {
      if (response.status === 401 && session) signOut();
      let detail = "";
      try {
        detail = JSON.parse(text).detail;
      } catch {}
      throw new Error(
        detail ||
          (response.status === 401
            ? "Check your email and password."
            : "Unable to complete request. Check your input and try again."),
      );
    }
    return text ? JSON.parse(text) : (undefined as T);
  }
  async function run(task: () => Promise<void>) {
    if (busy) return;
    wait(true);
    warn("");
    try {
      await task();
      reload((n) => n + 1);
    } catch (e) {
      warn((e as Error).message);
    } finally {
      wait(false);
    }
  }
  useEffect(() => {
    let active = true;
    async function update() {
      try {
        if (view === "Shop" || view === "Inventory") {
          const data = await api<Page>(
            "products?" +
              new URLSearchParams({ q, category, sort, page: String(page) }),
          );
          if (active) show(data);
        }
        if (session) {
          if (view === "Orders") {
            const data = await api<Receipt[]>("orders?page=" + page);
            if (active) list(data);
          }
          if (view === "Tracking" && receipt) {
            const data = await api<Receipt>("orders/" + receipt.id);
            if (active) track(data);
          }
          if (view === "Operations") {
            const data = await api<Overview>("admin/orders?page=" + page);
            if (active) overview(data);
          }
          if (["Shop", "Cart", "Details", "Checkout"].includes(view)) {
            const data = await api<Cart>("cart");
            if (active) bag(data);
          }
        }
      } catch (e) {
        if (active) warn((e as Error).message);
      } finally {
        if (active) load(false);
      }
    }
    load(true);
    const timer = setTimeout(update, view === "Shop" ? 150 : 0);
    const poll = ["Orders", "Tracking", "Operations"].includes(view)
      ? setInterval(update, 2500)
      : undefined;
    return () => {
      active = false;
      clearTimeout(timer);
      clearInterval(poll);
    };
  }, [session, view, page, q, category, sort, refresh, receipt?.id]);
  function change(id: number, n: number) {
    if (!session) return go("Sign in");
    run(async () => {
      await api("cart/" + id + "?qty=" + n, "PUT");
      key.current = "";
      bag(await api<Cart>("cart"));
      go("Cart");
    });
  }
  function add(p: Product) {
    return (
      <button
        className="accent"
        disabled={!p.stock || busy}
        onClick={() =>
          change(
            p.id,
            (cart.items.find((i) => i.product === p.id)?.qty ?? 0) + 1,
          )
        }
      >
        <Plus size={16} />
        {p.stock ? "Add" : "Sold out"}
      </button>
    );
  }
  function pager(hasNext: boolean) {
    return (
      <footer>
        <button disabled={!page} onClick={() => setPage(page - 1)}>
          Previous
        </button>
        Page {page + 1}
        <button disabled={!hasNext} onClick={() => setPage(page + 1)}>
          Next
        </button>
      </footer>
    );
  }
  function lines(data: Cart) {
    return (
      <>
        {data.items.map((i) => (
          <article key={i.product}>
            <strong>{i.name}</strong>
            {view === "Cart" ? (
              <div>
                <button
                  disabled={busy}
                  onClick={() => change(i.product, i.qty - 1)}
                >
                  −
                </button>{" "}
                {i.qty}{" "}
                <button
                  disabled={busy}
                  onClick={() => change(i.product, i.qty + 1)}
                >
                  +
                </button>
                <button disabled={busy} onClick={() => change(i.product, 0)}>
                  Remove
                </button>
              </div>
            ) : (
              <span>× {i.qty}</span>
            )}
            <b>{money(i.qty * i.cents)}</b>
          </article>
        ))}
        <article>
          Total <strong>{money(data.total)}</strong>
        </article>
      </>
    );
  }
  function orders(rows: Receipt[], manage = false) {
    return (
      <>
        {rows.map((r) => (
          <article key={r.id}>
            <strong>#{r.id}</strong>
            <span>{new Date(r.created).toLocaleString()}</span>
            <b>{money(r.total)}</b>
            <mark>{r.status}</mark>
            {manage ? (
              ["PAID", "SHIPPED"].includes(r.status) && (
                <button
                  disabled={busy}
                  onClick={() =>
                    run(async () => {
                      await api(
                        "admin/orders/" +
                          r.id +
                          "?status=" +
                          (r.status === "PAID" ? "SHIPPED" : "DELIVERED"),
                        "POST",
                      );
                    })
                  }
                >
                  {r.status === "PAID" ? "Ship" : "Deliver"}
                </button>
              )
            ) : (
              <button
                onClick={() =>
                  run(async () => {
                    track(await api<Receipt>("orders/" + r.id));
                    go("Tracking");
                  })
                }
              >
                Track
              </button>
            )}
          </article>
        ))}
        {!rows.length && !loading && <p>No orders on this page.</p>}
        {pager(rows.length === 20)}
      </>
    );
  }
  const inventory = view === "Inventory";
  return (
    <>
      <header>
        <nav>
          <button className="brand" onClick={() => go("Shop")}>
            <Layers />
            OrderFlow
          </button>
          {[
            "Shop",
            ...(session ? ["Orders"] : []),
            ...(session?.admin ? ["Operations", "Inventory"] : []),
          ].map((v) => (
            <button key={v} aria-current={v === view} onClick={() => go(v)}>
              {v}
            </button>
          ))}
          <div className="spacer" />
          {session ? (
            <>
              <button onClick={signOut}>Sign out</button>
              <button className="dark" onClick={() => go("Cart")}>
                <ShoppingBag size={16} />
                Cart ({cart.items.reduce((n, i) => n + i.qty, 0)})
              </button>
            </>
          ) : (
            <button className="dark" onClick={() => go("Sign in")}>
              Sign in
            </button>
          )}
        </nav>
      </header>
      <main>
        <small>
          ORDERFLOW / {session?.admin ? "ADMIN" : "STORE"}{" "}
          {loading ? " · Loading…" : ""}
        </small>
        <h1>{view === "Shop" ? "Everyday gear" : view}</h1>
        {error && <p role="alert">{error}</p>}
        {(view === "Shop" || inventory) && (
          <>
            <section className="tools">
              <label>
                <Search size={18} />
                <input
                  aria-label="Search"
                  placeholder="Search products"
                  value={q}
                  onChange={(e) => {
                    search(e.target.value);
                    setPage(0);
                  }}
                />
              </label>
              <select
                aria-label="Category"
                value={category}
                onChange={(e) => {
                  filter(e.target.value);
                  setPage(0);
                }}
              >
                <option value="">All categories</option>
                {catalog.categories.map((c) => (
                  <option key={c}>{c}</option>
                ))}
              </select>
              <select
                aria-label="Sort"
                value={sort}
                onChange={(e) => {
                  order(e.target.value);
                  setPage(0);
                }}
              >
                <option value="new">Newest first</option>
                <option value="first">Oldest first</option>
                <option value="low">Price ↑</option>
                <option value="high">Price ↓</option>
              </select>
              {inventory && (
                <button
                  className="dark"
                  onClick={() => {
                    select(undefined);
                    go("New product");
                  }}
                >
                  New product
                </button>
              )}
            </section>
            <div className="grid">
              {catalog.items.map((p) => (
                <section className="card" key={p.id}>
                  <button
                    className="tile"
                    onClick={() =>
                      run(async () => {
                        select(await api<Product>("products/" + p.id));
                        go(inventory ? "Edit product" : "Details");
                      })
                    }
                  >
                    <Artwork id={p.id} />
                    <small>
                      {p.category} · {p.stock} available
                    </small>
                    <strong>{p.name}</strong>
                  </button>
                  <div className="row">
                    <b>{money(p.cents)}</b>
                    {inventory ? (
                      <button
                        onClick={() => {
                          select(p);
                          go("Edit product");
                        }}
                      >
                        Edit
                      </button>
                    ) : (
                      add(p)
                    )}
                  </div>
                </section>
              ))}
            </div>
            {!catalog.total && !loading && <p>No matching products.</p>}
            {pager((page + 1) * 6 < catalog.total)}
          </>
        )}
        {view === "Details" && product && (
          <section className="panel">
            <Artwork id={product.id} />
            <h2>{product.name}</h2>
            <p>{product.description}</p>
            <article>
              {money(product.cents)} · {product.stock} available {add(product)}
            </article>
          </section>
        )}
        {["Register", "Sign in"].includes(view) && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const data = Object.fromEntries(new FormData(e.currentTarget));
              run(async () => {
                if (view === "Register") await api("register", "POST", data);
                const s = await api<Session>("login", "POST", data);
                setSession(s);
                go(s.admin ? "Operations" : "Shop");
              });
            }}
          >
            <label>
              Email
              <input name="email" type="email" required />
            </label>
            <label>
              Password
              <input
                name="password"
                type="password"
                required
                minLength={10}
                maxLength={72}
                placeholder="At least 10 characters"
              />
            </label>
            <button disabled={busy} className="accent">
              {view}
              <ArrowRight size={16} />
            </button>
            <button
              type="button"
              onClick={() => go(view === "Register" ? "Sign in" : "Register")}
            >
              {view === "Register" ? "Back to sign in" : "Create account"}
            </button>
          </form>
        )}
        {["Cart", "Checkout"].includes(view) && (
          <section className="panel">
            {cart.items.length ? (
              <>
                {lines(cart)}
                {view === "Cart" ? (
                  <button className="accent" onClick={() => go("Checkout")}>
                    Checkout
                  </button>
                ) : (
                  <>
                    <label>
                      Payment simulation
                      <select
                        value={mode}
                        onChange={(e) => {
                          pay(e.target.value);
                          key.current = "";
                        }}
                      >
                        {[
                          "SUCCESS",
                          "FAIL",
                          "DELAY",
                          "RETRY",
                          "DUPLICATE",
                          "DEAD",
                        ].map((m) => (
                          <option key={m}>{m}</option>
                        ))}
                      </select>
                    </label>
                    <p>No card required. No money changes hands.</p>
                    <button
                      className="accent"
                      disabled={busy}
                      onClick={() =>
                        run(async () => {
                          key.current ||= crypto.randomUUID();
                          const id = await api<number>(
                            "orders?mode=" + mode,
                            "POST",
                            undefined,
                            key.current,
                          );
                          track(await api<Receipt>("orders/" + id));
                          key.current = "";
                          bag({ items: [], total: 0 });
                          go("Tracking");
                        })
                      }
                    >
                      Place order
                    </button>
                  </>
                )}
              </>
            ) : (
              <p>Your cart is empty.</p>
            )}
          </section>
        )}
        {view === "Tracking" && receipt && (
          <section className="panel">
            <article>
              <h2>Order #{receipt.id}</h2>
              <mark>{receipt.status}</mark>
            </article>
            {lines(receipt)}
            <p>Payment simulation · {receipt.mode}</p>
            {receipt.status === "PENDING" && (
              <button
                disabled={busy}
                onClick={() =>
                  run(async () => {
                    await api("orders/" + receipt.id + "/cancel", "POST");
                  })
                }
              >
                Cancel order
              </button>
            )}
          </section>
        )}
        {view === "Orders" && orders(history)}
        {view === "Operations" && admin && (
          <>
            <div className="stats">
              {Object.entries(admin.stats).map(([name, n]) => (
                <section className="card" key={name}>
                  <small>{name}</small>
                  <h2>{n}</h2>
                </section>
              ))}
            </div>
            <h2>Recent orders</h2>
            {orders(admin.orders, true)}
          </>
        )}
        {["New product", "Edit product"].includes(view) && (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const d = Object.fromEntries(new FormData(e.currentTarget));
              run(async () => {
                await api(
                  "admin/products" +
                    (product
                      ? "/" + product.id + "?expectedStock=" + product.stock
                      : ""),
                  product ? "PUT" : "POST",
                  { ...d, cents: Number(d.cents), stock: Number(d.stock) },
                );
                filter("");
                search("");
                go("Inventory");
              });
            }}
          >
            {(
              ["name", "category", "description", "cents", "stock"] as const
            ).map((field) => (
              <label key={field}>
                {field === "cents" ? "Price in cents" : field}
                <input
                  required
                  name={field}
                  type={["stock", "cents"].includes(field) ? "number" : "text"}
                  min={field === "cents" ? 1 : 0}
                  defaultValue={product?.[field]}
                />
              </label>
            ))}
            <button disabled={busy} className="accent">
              Save product
            </button>
          </form>
        )}
      </main>
    </>
  );
}
