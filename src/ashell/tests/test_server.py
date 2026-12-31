import http.client
import json
import sys
import threading
import unittest
from unittest.mock import Mock, patch
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from streaksaver import LocalServer, sample
import tiktok


class LocalTest(unittest.TestCase):
    def setUp(self):
        with patch("session_keychain.for_device",return_value=None):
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

    def opt_in(self, value):
        headers={"Origin":self.server.origin,"X-Streak-Saver":"1","X-Remember":"1"}
        return self.request("POST","connect",headers,value)

    @patch("tiktok.streaks",return_value=b"fixture")
    def test_save_requires_explicit_choice_and_matching_import(self, _):
        key=self.server.keychain=Mock()
        key.exists.return_value=False
        secret="s"*32
        self.assertEqual(json.loads(self.post("storage")[2]),{"state":"available"})
        self.assertIsNone(self.post("connect",secret)[1].get("X-Import-Ticket"))
        self.assertEqual(self.post("remember","guessed")[0],409)
        ticket=self.opt_in(secret)[1]["X-Import-Ticket"]
        self.assertTrue(ticket)
        self.assertNotIn(secret,ticket)
        self.post("disconnect")
        self.assertEqual(self.post("remember",ticket)[0],409)
        ticket=self.opt_in(secret)[1]["X-Import-Ticket"]
        key.save.assert_not_called()
        self.assertEqual(self.post("remember",ticket)[0],204)
        self.assertEqual(self.post("remember",ticket)[0],409)
        key.save.assert_called_once_with(secret)
        key.load.assert_not_called()

    @patch("tiktok.streaks",return_value=b"fixture")
    def test_no_storage_and_failed_save_are_memory_only(self,_):
        self.assertEqual(json.loads(self.post("storage")[2]),{"state":"unavailable"})
        secret="m"*32
        self.assertIsNone(self.opt_in(secret)[1].get("X-Import-Ticket"))
        key=self.server.keychain=Mock()
        key.exists.side_effect=OSError(secret)
        key.save.side_effect=OSError(secret)
        self.assertEqual(json.loads(self.post("storage")[2]),{"state":"unavailable"})
        ticket=self.opt_in(secret)[1]["X-Import-Ticket"]
        code,_,body=self.post("remember",ticket)
        self.assertEqual(code,409)
        self.assertNotIn(secret.encode(),body)
        self.assertEqual(self.post("refresh")[0],200)
        self.assertEqual(self.server.session,secret)
        self.post("disconnect")
        self.assertIsNone(self.server.session)

    @patch("tiktok.streaks",return_value=b"fixture")
    def test_reconnect_returns_only_streaks_and_forget_removes_both(self, read):
        key=self.server.keychain=Mock()
        secret="s"*32
        key.exists.return_value=True
        key.load.return_value=secret
        self.assertEqual(json.loads(self.post("storage")[2]),{"state":"saved"})
        key.load.assert_not_called()
        self.assertEqual(self.request("GET","reconnect")[0],404)
        self.assertEqual(self.post("reconnect","unexpected")[0],400)
        self.assertEqual(self.request("POST","reconnect",{"X-Streak-Saver":"1"})[0],403)
        self.assertEqual(self.request("POST","forget")[0],403)
        read.assert_not_called()
        key.load.assert_not_called()
        key.forget.assert_not_called()
        code,headers,body=self.post("reconnect")
        self.assertEqual((code,body),(200,b"fixture"))
        self.assertNotIn(secret,str(headers))
        key.load.assert_called_once_with()
        read.assert_called_once_with(secret)
        self.assertEqual(self.post("disconnect")[0],204)
        key.forget.assert_not_called()
        self.assertEqual(self.post("reconnect")[0],200)
        self.assertEqual(self.post("forget")[0],204)
        self.assertIsNone(self.server.session)
        key.forget.assert_called_once_with()
        self.assertEqual(self.post("refresh")[0],400)

    @patch("tiktok.streaks")
    def test_missing_or_locked_keychain(self,read):
        self.assertEqual(self.post("reconnect")[0],400)
        self.assertEqual(self.post("forget")[0],409)
        key=self.server.keychain=Mock()
        key.load.return_value=None
        self.assertEqual(self.post("reconnect")[0],400)
        key.load.side_effect=OSError("private detail")
        code,_,body=self.post("reconnect")
        self.assertEqual(code,400)
        self.assertNotIn(b"private detail",body)
        read.assert_not_called()
        key.forget.side_effect=OSError("private detail")
        self.server.session="temporary"
        self.assertEqual(self.post("forget")[0],409)
        self.assertIsNone(self.server.session)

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
