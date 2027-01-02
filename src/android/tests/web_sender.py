"""Offline Chromium fixtures for the exact script packaged in the APK. Requires Playwright."""
from pathlib import Path
from playwright.sync_api import sync_playwright

script = (Path(__file__).parents[1] / 'assets/tiktok_automation.js').read_text(encoding='utf8')
with sync_playwright() as playwright:
    browser = playwright.chromium.launch()
    page = browser.new_page()
    page.route("**/*", lambda route: route.fulfill(content_type="text/html", body="""
    <div data-e2e="conversation-item" onclick="openChat('ari')"><a href="/@ari">Sam</a></div>
    <header data-e2e="chat-header"><a href="/@ariel">Sam</a></header>
    <div contenteditable="true" role="textbox"></div>
    <script>
    const header=document.querySelector("header");
    function openChat(user){header.querySelector("a").href="/@"+user}
    window.sends=0;
    document.addEventListener("keydown",e=>{if(e.key==="Enter"){window.sends++; e.preventDefault()}});
    </script>
    """))
    page.goto("https://www.tiktok.com/messages?lang=en")
    message = "Hey 🔥 ' \" \\\\ </script>"
    def step(action, name='ari', group=False):
        return page.evaluate('args => (' + script + ')(...args)', [action, name, group, message, 0])
    assert step('seek') == 'opening'
    assert step('seek') == 'ready'
    page.locator('[role=textbox]').fill("draft")
    assert step('type') == 'web_draft'
    page.locator('[role=textbox]').fill("")
    assert step('type') == 'typed'
    page.evaluate("openChat('ariel')")
    assert step('submit') == 'web_chat' and not page.evaluate("window.sends")
    page.evaluate("openChat('ari')")
    assert step('submit') == 'submitted' and page.evaluate("window.sends") == 1
    page.locator('[role=textbox]').fill("other")
    assert step('submit') == 'web_editor'
    page.evaluate("header.innerHTML='<div data-e2e=group-name>Weekend</div><span>8 members</span>'")
    assert step('seek', 'Weekend', True) == 'ready'
    assert step('seek', 'Week', True) != 'ready'
    assert step('submit') == 'web_chat'
    page.goto("https://example.org/messages")
    assert step('submit') == 'web_page'
    print("Web sender fixtures passed")
    browser.close()
