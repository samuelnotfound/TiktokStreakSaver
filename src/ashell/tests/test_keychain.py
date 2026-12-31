"""Check native query scope and error handling without loading Apple frameworks."""
import ctypes
from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import session_keychain as vault


class QueryTest(unittest.TestCase):
    def setUp(self):
        # Real ctypes buffers, simulated CoreFoundation objects and status codes.
        self.store = store = vault._Keychain.__new__(vault._Keychain)
        store.c = ctypes
        store.cf, store.sec = Mock(), Mock()
        store.keys = {name:index for index,name in enumerate((
            "Class","ClassGenericPassword","AttrService","AttrAccount","AttrSynchronizable",
            "AttrAccessible","AttrAccessibleWhenUnlockedThisDeviceOnly","ValueData",
            "ReturnAttributes","ReturnData"),start=1)}
        store.no, store.yes = 12, 13
        store.callbacks = (14,15)
        store.cf.CFStringCreateWithCString.side_effect = lambda _,s,enc: {
            vault._SERVICE:21, vault._ACCOUNT:22
        }[s]
        store.cf.CFDataCreate.return_value = 23
        store.cf.CFDictionaryCreate.side_effect = self.query
        store.cf.CFGetTypeID.return_value = store.cf.CFDataGetTypeID.return_value = 30
        self.token = b"x"*32
        self.data = ctypes.create_string_buffer(self.token)
        store.cf.CFDataGetLength.return_value = len(self.token)
        store.cf.CFDataGetBytePtr.return_value = ctypes.addressof(self.data)
        def lookup(q,result):
            ctypes.cast(result,ctypes.POINTER(ctypes.c_void_p))[0]=25
            return 0
        store.sec.SecItemCopyMatching.side_effect = lookup

    def query(self,_,keys,values,n,*callbacks):
        self.fields=dict(zip(keys[:n],values[:n]))
        self.assertEqual(self.fields[1],2)  # generic password
        self.assertEqual(self.fields[3],21) # fixed service
        self.assertEqual(self.fields[4],22) # fixed account
        self.assertEqual(self.fields[5],12) # sync disabled
        return 24

    def test_scoped_item(self):
        self.store.sec.SecItemAdd.return_value=0
        self.store.save(self.token.decode())
        self.assertEqual(self.fields[6],7) # when unlocked, this device only
        self.assertEqual(self.fields[8],23)
        self.assertTrue(self.store.exists())
        self.assertIn(9,self.fields)
        self.assertNotIn(10,self.fields)
        self.store.cf.CFDataGetBytePtr.assert_not_called()
        self.assertEqual(self.store.load(),self.token.decode())
        self.assertIn(10,self.fields)
        self.store.sec.SecItemDelete.return_value=0
        self.store.forget()
        self.assertEqual(len(self.fields),4)
        self.assertEqual(self.store.cf.CFRelease.call_count,15)

    def test_unavailable_and_malformed_values(self):
        self.store.cf.CFDataGetLength.return_value=2048
        with self.assertRaises(vault.Unavailable):
            self.store.load()
        self.store.sec.SecItemAdd.return_value=-25299
        with self.assertRaises(vault.Unavailable):
            self.store.save(self.token.decode())
        self.store.sec.SecItemCopyMatching.side_effect=None
        self.store.sec.SecItemCopyMatching.return_value=-25300
        self.assertFalse(self.store.exists())
        self.store.sec.SecItemCopyMatching.return_value=-25308
        with self.assertRaises(vault.Unavailable):
            self.store.load()
        self.store.sec.SecItemDelete.return_value=-25308
        with self.assertRaises(vault.Unavailable):
            self.store.forget()

    def test_unavailable_framework(self):
        with patch.object(sys,"platform","ios"), patch.object(ctypes,"CDLL",side_effect=OSError):
            self.assertIsNone(vault.for_device())
