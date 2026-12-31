import http.client
import json
import sys
import threading
import unittest
from unittest.mock import patch
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from streaksaver import LocalServer, sample
import tiktok


class LocalTest(unittest.TestCase):
    def setUp(self):
        self.server = LocalServer()
        self.thread = threading.Thread(target=self.server.run, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.server.running = False
        self.thread.join(timeout=2)
        self.server.server_close()
        self.assertFalse(self.thread.is_alive())

    def request(self, method, route, headers=None, body=None):
        client = http.client.HTTPConnection(*self.server.server_address, timeout=3)
        try:
            client.request(method, route if route.startswith("/") else self.server.prefix + route,
                           headers=headers or {}, body=body)
            response = client.getresponse()
            return response.status, response.headers, response.read()
        finally:
            client.close()

    def test_offline(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")
        code, headers, data = self.request("GET", "sample")
        self.assertEqual(code, 200)
        self.assertEqual(headers["Cache-Control"], "no-store")
        self.assertIn("frame-ancestors 'none'", headers["Content-Security-Policy"])
        self.assertEqual(len(json.loads(data)["names"]), 8)
        code, headers, data = self.request("GET", "reader.wasm")
        self.assertEqual((code, headers["Content-Type"],data[:4]), (200,"application/wasm",b"\x00asm"))

    def test_route_guards(self):
        for path in ("/", "/sample", "../streaksaver.py", "%2e%2e/", "send", "restore"):
            self.assertEqual(self.request("GET", path)[0], 404)
        for headers in ({"Origin":"https://example.com"}, {"Host":"localhost"},
                        {"Sec-Fetch-Site":"cross-site"}):
            self.assertEqual(self.request("GET", "sample", headers)[0], 404)
        self.assertEqual(self.request("POST", "quit")[0], 403)
        self.assertTrue(self.server.running)
        self.assertEqual(self.request("POST", "quit", {"X-Streak-Saver":"1"})[0], 204)


    def post(self,route,value=""):
        headers={"Origin": self.server.origin, "X-Streak-Saver":"1"}
        return self.request("POST",route,headers,value)

    @patch("tiktok.HTTPSConnection")
    def test_streak_only(self, connection):
        fixture=sample(int(time.time()))[0]
        secret="f"*32
        transport=connection.return_value
        reply=transport.getresponse.return_value.__enter__.return_value
        reply.status=200
        reply.getheader.return_value="application/x-protobuf"
        reply.read.return_value=fixture
        self.assertEqual(self.post("refresh")[0],400)
        self.assertEqual(self.post("connect",secret)[2],fixture)
        self.assertEqual(connection.call_args.args,("api-va.tiktokv.com",))
        self.assertTrue(connection.call_args.kwargs["context"].check_hostname)
        transport.request.assert_called_once_with("GET","/tiktok/v1/im/streaks/get",
            headers={"Cookie":"sessionid="+secret,"Accept-Encoding":"identity"})
        self.assertEqual(self.post("refresh")[2],fixture)
        reply.status=302
        reply.getheader.return_value="https://www.tiktok.com/@demo"
        self.assertEqual(json.loads(self.post("name","101")[2]),{"name":"@demo"})
        transport.request.assert_called_with("GET","/share/user/101")
        self.assertEqual(connection.call_args.args,("www.tiktok.com",))
        self.assertEqual(transport.close.call_count,3)
        self.assertEqual(self.post("disconnect")[0],204)
        self.assertIsNone(self.server.session)
        self.assertEqual(self.post("refresh")[0],400)
        self.assertEqual(self.post("name","101")[0],403)

    @patch("tiktok.HTTPSConnection")
    def test_malformed_expired_and_redirects(self, connection):
        secret="e"*32
        for text in ("", "sessionid="+secret, secret+";key=other", secret+"\r\n", "短"*32):
            self.assertFalse(tiktok.valid_session(text))
        self.assertEqual(self.post("connect",secret+";more")[0],400)
        self.assertEqual(self.post("connect","A"*513)[0],413)
        self.assertEqual(self.post("send")[0],404)
        self.assertEqual(self.post("restore")[0],404)
        connection.assert_not_called()
        transport=connection.return_value
        reply=transport.getresponse.return_value.__enter__.return_value
        reply.getheader.return_value="https://bad.invalid/@wrong"
        for code in (302,401,403,429,500,200):
            reply.status=code
            result=self.post("connect",secret)
            self.assertEqual(result[0],400)
            self.assertNotIn(secret.encode(),result[2])
            self.assertIsNone(self.server.session)
        self.assertEqual(transport.request.call_count,6)
        reply.status=302
        self.assertIsNone(tiktok.username("101"))
        reply.status=200
        reply.getheader.return_value="application/x-protobuf"
        reply.read.return_value=b"a"*(tiktok.MAX_BYTES+1)
        self.assertEqual(self.post("connect",secret)[0],400)
        transport.request.side_effect=TimeoutError(secret)
        result=self.post("connect",secret)
        self.assertEqual(result[0],400)
        self.assertNotIn(secret.encode(),result[2])
        self.assertEqual(transport.close.call_count,9)

    def test_timeout_clears_session(self):
        self.server.session="sample"
        self.server.wall_expiry=time.time()-1
        self.thread.join(timeout=2)
        self.assertFalse(self.thread.is_alive())
        self.assertIsNone(self.server.session)

    def test_disconnect_during_request(self):
        began,finish=threading.Event(),threading.Event()
        def delayed(_):
            began.set()
            finish.wait(5)
            return b"sample"
        with patch("tiktok.streaks",side_effect=delayed):
            output=[]
            call=threading.Thread(target=lambda:output.append(self.post("connect","a"*32)))
            call.start()
            self.assertTrue(began.wait(2))
            self.assertEqual(self.post("disconnect")[0],204)
            finish.set()
            call.join(3)
            self.assertEqual(output[0][0],400)
            self.assertIsNone(self.server.session)


if __name__ == "__main__":
    unittest.main()
