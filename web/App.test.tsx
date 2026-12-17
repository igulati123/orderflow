import React from "react";
import { test, expect, vi, afterEach } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import App, { money } from "./App";
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
test("failed requests show an error and leave navigation usable", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn(
      async () =>
        new Response('{"detail":"Catalog unavailable"}', { status: 503 }),
    ),
  );
  render(<App />);
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Catalog unavailable",
  );
  fireEvent.click(screen.getByText("Sign in"));
  expect(screen.getByLabelText("Email")).toBeTruthy();
});
test("renders cents as USD", () => expect(money(105)).toBe("$1.05"));
test("catalog blocks sold out products and asks guests to sign in", async () => {
  vi.stubGlobal(
    "fetch",
    vi.fn(
      async () =>
        new Response(
          JSON.stringify({
            categories: ["Gear"],
            total: 2,
            items: [
              { id: 1, stock: 0, name: "One", cents: 500 },
              { id: 2, stock: 3, name: "Two", cents: 900 },
            ],
          }),
        ),
    ),
  );
  render(<App />);
  expect(
    ((await screen.findByText("Sold out")) as HTMLButtonElement).disabled,
  ).toBe(true);
  fireEvent.click(screen.getByText("Add"));
  expect(screen.getByText("Create account")).toBeTruthy();
});
