"""Read-only HTTPS requests. No cookie jar, redirects, proxies or request logging."""
from http.client import HTTPSConnection, HTTPException
import re
import ssl
from urllib.parse import urljoin, urlsplit

MAX_BYTES = 4 * 1024 * 1024
STREAK_HOST = "api-va.tiktokv.com"
STREAK_PATH = "/tiktok/v1/im/streaks/get"
PUBLIC_HOST = "www.tiktok.com"


class ImportProblem(Exception):
    """Only these bounded messages may be displayed in the UI."""


def valid_session(value):
    # One opaque cookie value. Never accept an entire cookie jar or arbitrary headers.
    return isinstance(value, str) and not value.startswith("sessionid=") and re.fullmatch(r"[A-Za-z0-9._~%+\-/=]{16,512}",value) is not None


def streaks(session):
    if not valid_session(session):
        raise ImportProblem("Enter just the sessionid value from your own signed-in session.")
    conn = HTTPSConnection(STREAK_HOST, timeout=10, context=ssl.create_default_context())
    try:
        conn.request("GET", STREAK_PATH, headers={
            "Cookie": "sessionid=" + session, "Accept-Encoding": "identity"
        })
        with conn.getresponse() as response:
            if response.status in (401,403):
                raise ImportProblem("TikTok declined this session. Check your sign-in in TikTok.")
            if response.status == 429:
                raise ImportProblem("TikTok asked us to wait. Try again later.")
            if response.status != 200 or "protobuf" not in response.getheader("Content-Type","").lower():
                raise ImportProblem("TikTok didn’t return a streak list. Check the session or try later.")
            data = response.read(MAX_BYTES + 1)
            if not data or len(data) > MAX_BYTES:
                raise ImportProblem("TikTok returned an empty or oversized streak list.")
            return data
    except (OSError,HTTPException):
        raise ImportProblem("Couldn’t reach TikTok. Check your connection and try again.") from None
    finally:
        conn.close()


def username(user_id):
    """Use only the public redirect. This connection never receives a session."""
    if not isinstance(user_id,str) or not re.fullmatch(r"[1-9][0-9]{0,18}",user_id):
        return None
    conn = HTTPSConnection(PUBLIC_HOST, timeout=5, context=ssl.create_default_context())
    try:
        conn.request("GET", "/share/user/" + user_id)
        with conn.getresponse() as response:
            if response.status not in (301,302,303,307,308):
                return None
            url = urlsplit(urljoin("https://" + PUBLIC_HOST, response.getheader("Location","")))
            if url.scheme != "https" or url.netloc != PUBLIC_HOST:
                return None
            match = re.fullmatch(r"/@([A-Za-z0-9._]{1,64})/?",url.path)
            return "@" + match[1] if match else None
    except (OSError,HTTPException,ValueError):
        return None
    finally:
        conn.close()
