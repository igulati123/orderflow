import React from "react";
import { test, expect, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import App, { money } from "./App";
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
