"""Exercise optional saving with an in-memory stand-in. Never access real accounts."""
from pathlib import Path
from unittest.mock import Mock, patch
import sys
import threading
import time

from playwright.sync_api import sync_playwright

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from streaksaver import LocalServer, sample


def check(engine):
    key=Mock()
    key.exists.return_value=False
    secret="fake_"+"z"*30
    with patch("session_keychain.for_device",return_value=key), \
         patch("tiktok.streaks",return_value=b"broken") as read, \
         patch("tiktok.username",return_value=None), LocalServer() as server:
        thread=threading.Thread(target=server.run,daemon=True)
        thread.start()
        browser=engine.launch()
        try:
            page=browser.new_page(viewport={"width":390,"height":844},is_mobile=True,has_touch=True)
            page.set_default_timeout(6500)
            page.route("**/*",lambda route:route.continue_() if route.request.url.startswith(server.url) else route.abort())
            def tap(label):
                page.get_by_text(label,exact=True).first.tap()
            def connect():
                tap("Import from TikTok")
                field=page.get_by_label("TikTok session ID")
                field.fill(secret)
                toggle=page.get_by_role("switch")
                assert not toggle.is_checked()
                toggle.tap()
                assert toggle.is_checked()
                tap("Import streaks")
            page.goto(server.url)
            connect()
            page.locator("#notice").wait_for()
            key.save.assert_not_called()
            assert server.session is None
            read.return_value=sample(int(time.time()))[0]
            connect()
            page.locator(".chart strong").wait_for()
            key.save.assert_called_once_with(secret)
            assert secret not in page.content()
            assert page.evaluate("!localStorage.length && !sessionStorage.length")
            assert page.context.cookies()==[]
            key.load.assert_not_called()
            key.exists.return_value=True
            key.load.return_value=secret
            page.get_by_text("Settings",exact=True).tap()
            tap("End session")
            page.get_by_text("Session ended",exact=True).wait_for()
            key.forget.assert_not_called()
            with LocalServer() as restarted:
                second=threading.Thread(target=restarted.run,daemon=True)
                second.start()
                try:
                    page.unroute("**/*")
                    page.route("**/*",lambda route:route.continue_() if route.request.url.startswith(restarted.url) else route.abort())
                    page.goto(restarted.url)
                    page.get_by_text("Reconnect to TikTok",exact=True).wait_for()
                    key.load.assert_not_called()
                    tap("Reconnect to TikTok")
                    page.locator(".chart strong").wait_for()
                    key.load.assert_called_once_with()
                    read.assert_called_with(secret)
                    assert secret not in page.content()
                    assert page.evaluate("!localStorage.length && !sessionStorage.length")
                    tap("Settings")
                    tap("Forget saved session")
                    page.get_by_label("Close",exact=True).tap()
                    key.forget.assert_not_called()
                    tap("Forget saved session")
                    tap("Forget session")
                    page.get_by_text("Import from TikTok",exact=True).wait_for()
                    key.forget.assert_called_once_with()
                    assert restarted.session is None
                finally:
                    restarted.running=False
                    second.join(timeout=2)
            print(engine.name,"save, restart, reconnect, cancel and forget passed",flush=True)
        finally:
            browser.close()
            server.running=False
            thread.join(timeout=2)


if __name__ == "__main__":
    with sync_playwright() as pw:
        for browser in (pw.webkit,pw.chromium):
            check(browser)
