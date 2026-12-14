"""Run with Playwright and Chromium. No live network needed."""
from pathlib import Path
from playwright.sync_api import sync_playwright

script = (Path(__file__).parents[1] / "app/src/main/assets/reader.js").read_text()
url = "https://news.mit.edu/2026/test-0101"
html = "<main><h1>Title</h1><article><p><a href='#'>One two</a> three</p>" + "<p>four five</p>" * 80 + "</article></main>"
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path="/usr/bin/chromium", args=["--no-sandbox"])
    context = browser.new_context(viewport={"width": 390, "height": 420})
    context.route("**/*", lambda route: route.fulfill(content_type="text/html", body=html))
    page = context.new_page()
    page.clock.install()
    page.clock.pause_at(page.evaluate("Date.now()+1000"))
    speed = 240
    def visit(address):
        page.goto(address)
        page.evaluate(script, speed)
        page.evaluate(script, speed)
    visit(url)
    play = page.locator("#play")
    active = page.locator("span[style]")
    assert play.count() == 1
    play.click()
    assert active.inner_text() == "Title"
    page.clock.run_for(250)
    assert active.inner_text() == "One"
    play.click()
    assert active.count() == 0 and page.locator("a").inner_text() == "One two"
    assert page.locator("#settings").count() == 0
    speed = 1200
    page.evaluate(script, speed)
    play.click()
    assert active.inner_text() == "One"
    page.clock.run_for(2000)
    assert page.evaluate("scrollY") > 0
    page.locator("#mit-news-reader").dispatch_event("pause")
    assert active.count() == 0
    visit(url + "b")
    play.click()
    assert active.inner_text() == "Title"
    visit(url + "?ref=test")
    assert page.locator("#mit-news-reader").get_attribute("data-wpm") == "1200"
    play.click()
    assert active.inner_text() == "five"
    page.clock.run_for(9000)
    assert active.count() == 0
    play.click()
    assert active.inner_text() == "Title"
    visit("https://example.org/2026/test")
    assert play.count() == 0
    browser.close()
