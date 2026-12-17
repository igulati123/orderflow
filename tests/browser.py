"""Exercise the production frontend through nginx."""
import os
import secrets
from playwright.sync_api import sync_playwright, expect

with sync_playwright() as playwright:
    browser = playwright.chromium.launch()
    page = browser.new_page(viewport={"width": 1360, "height": 960})
    page.set_default_timeout(12000)
    page.goto("http://localhost:3000")

    def click(text):
        page.get_by_role("button", name=text, exact=True).last.click()

    def shot(name):
        page.screenshot(path=f"evidence/{name}.png", full_page=True)

    def login(email, password, action="Sign in"):
        page.get_by_label("Email").fill(email)
        page.get_by_label("Password").fill(password)
        click(action)

    expect(page.get_by_text("Reading lamp")).to_be_visible()
    shot("store")
    click("Sign in")
    login("customer@shop.test", os.environ["CUSTOMER_KEY"])
    click("Sign out")
    click("Create account")
    login(secrets.token_hex(6)+"@example.org", secrets.token_hex(12), "Register")
    page.get_by_text("Wave microphone").click()
    click("Add")
    click("Checkout")
    click("Place order")
    expect(page.get_by_text("PAID", exact=True)).to_be_visible()
    shot("receipt")
    click("Orders")
    click("Track")
    expect(page.get_by_text("Wave microphone")).to_be_visible()
    click("Sign out")
    login("admin@shop.test", os.environ["ADMIN_KEY"])
    click("Ship")
    click("Deliver")
    expect(page.get_by_text("DELIVERED", exact=True)).to_be_visible()
    click("Inventory")
    page.get_by_text("Reading lamp").click()
    page.locator("input[name=stock]").fill("12")
    click("Save product")
    expect(page.get_by_text("Desk · 12 available")).to_be_visible()
    page.set_viewport_size({"width":390,"height":844})
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    shot("mobile")
    browser.close()
