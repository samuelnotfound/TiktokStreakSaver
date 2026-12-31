"""Run with Python Playwright. Uses synthetic data and permits only the local server."""
from pathlib import Path
from unittest.mock import Mock, patch
import sys
import threading
import time

from playwright.sync_api import sync_playwright

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from streaksaver import LocalServer, sample


def check(browser, width, shots=None):
    with patch("session_keychain.for_device",return_value=None), LocalServer() as server:
        # A stalled saved-login lookup must not prevent a temporary import.
        release_lookup = threading.Event()
        if width == 320:
            server.keychain = Mock()
            server.keychain.exists.side_effect = lambda: release_lookup.wait(timeout=15)
        worker = threading.Thread(target=server.run,daemon=True)
        worker.start()
        context = browser.new_context(viewport={"width": width,"height": 844}, is_mobile=True,
                                      device_scale_factor=1, has_touch=True)
        try:
            errors = []
            def restrict(route):
                if route.request.url.startswith(server.url):
                    route.continue_()
                else:
                    errors.append("unexpected network request")
                    route.abort()
            context.route("**/*", restrict)
            page = context.new_page()
            page.set_default_timeout(7000)
            page.on("pageerror",lambda e:errors.append(str(e)))
            page.on("console",lambda e: errors.append(e.text) if e.type=="error" else None)
            page.goto(server.url)
            page.locator(".welcome").wait_for(timeout=5000)
            def snap(name):
                assert page.evaluate("document.documentElement.scrollWidth <= window.innerWidth"), name
                if shots:
                    shots.mkdir(exist_ok=True,parents=True)
                    # Playwright injects a temporary capture stylesheet. The server
                    # deliberately refuses inline CSS. Functional runs above use
                    # the unmodified page with all console errors checked.
                    before=len(errors)
                    page.screenshot(path=shots / (name+".png"), full_page=True,caret="initial")
                    for e in errors[before:]:
                        assert "style-src" in e or "inline style" in e,e
                    del errors[before:]
            def click(selector):
                page.locator(selector).first.tap()
            snap("Welcome")
            with patch("tiktok.streaks",return_value=sample(int(time.time()))[0]) as read, \
                    patch("tiktok.username",side_effect=lambda uid:"@preview"+uid):
                page.get_by_text("Import from TikTok",exact=True).tap()
                assert page.get_by_role("switch").count()==0
                snap("Import")
                field=page.get_by_label("TikTok session ID")
                assert field.get_attribute("type")=="password"
                field.fill("d"*32)
                page.get_by_text("Import streaks",exact=True).tap()
                page.locator("#source",has_text="TikTok").wait_for()
                if width == 320:
                    server.keychain.exists.assert_called_once()
                    server.keychain.save.assert_not_called()
                    release_lookup.set()
                page.get_by_text("@preview101",exact=True).wait_for()
                assert "d"*32 not in page.content()
                assert page.evaluate("!localStorage.length && !sessionStorage.length")
                assert read.call_count==1
                click(".refresh")
                page.locator(".refresh:enabled").wait_for()
                assert read.call_count==2
                click("#source")
                page.get_by_text("Disconnect TikTok",exact=True).tap()
                page.get_by_text("Explore sample streaks",exact=True).wait_for()
                assert server.session is None
            page.get_by_text("Explore sample streaks",exact=True).tap()
            page.locator(".chart strong").wait_for()
            assert page.locator(".chart strong").text_content()=="8"
            assert page.locator(".legend strong").all_text_contents()==["5","2","1"]
            snap("Home")
            click(".restore-action")
            page.locator("dialog[open]").wait_for()
            assert "Kai Lee" in page.locator("dialog").inner_text()
            snap("Details")
            click("#close-sheet")
            click(".link")
            assert page.locator(".person").count()==8
            snap("Friends")
            click("[data-tab=settings]")
            snap("Settings")
            page.locator("select").first.select_option(label="Light")
            page.locator("select").last.select_option(label="Name")
            click("[data-tab=friends]")
            assert page.locator(".person strong").first.inner_text()=="Eli Chen"
            click("[data-tab=home]")
            snap("Light")
            click("#source")
            page.locator("#file-input").set_input_files({"name":"sample.pb","mimeType":"application/octet-stream",
                                                        "buffer":sample(int(time.time()))[0]})
            page.locator("#source",has_text="Local file").wait_for()
            assert page.locator(".chart strong").text_content()=="8"
            assert "Mika" not in page.locator("#page").inner_text()
            page.locator("#file-input").set_input_files({"name":"broken.pb","mimeType":"application/octet-stream","buffer":b"broken"})
            page.locator("#notice").wait_for()
            assert page.locator(".chart strong").text_content()=="8"
            click(".refresh")
            page.locator("#notice").wait_for(state="hidden")
            click("[data-tab=settings]")
            page.get_by_text("End session",exact=True).tap()
            page.get_by_text("Session ended",exact=True).wait_for()
            assert not errors,errors
        finally:
            release_lookup.set()
            context.close()
            server.running=False
            worker.join(timeout=2)

if __name__ == "__main__":
    with sync_playwright() as pw:
        for engine in [a for a in sys.argv[1:] if not a.startswith("--")] or ["chromium","webkit"]:
            browser=getattr(pw,engine).launch()
            try:
                for width in (320,390,430):
                    check(browser,width)
                    print(engine, width, "passed",flush=True)
                if "--screenshots" in sys.argv:
                    check(browser,390,Path("build/ashell")/engine)
            finally:
                browser.close()
