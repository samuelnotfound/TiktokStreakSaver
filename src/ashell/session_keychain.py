"""One optional device-local generic password for the a-Shell streak reader.

Only the Python server uses the item. The page never receives the saved value.
No disk, browser storage or third-party keyring fallback.
"""
from contextlib import ExitStack
import os
import sys

import tiktok

_SERVICE = b"com.samuelnotfound.tiktokstreaksaver.ashell"
_ACCOUNT = b"private-streak-reader-v1"
_NOT_FOUND = -25300


class Unavailable(Exception):
    """Keychain is absent, locked or rejected the operation."""


def for_device():
    if sys.platform != "ios" and not (
        sys.platform == "darwin" and os.uname().machine.startswith(("iPhone", "iPad", "iPod"))
    ):
        return None
    try:
        import ctypes
        return _Keychain(ctypes)
    except (AttributeError, ImportError, OSError, ValueError, TypeError, Unavailable):
        return None


class _Keychain:
    def __init__(self, c):
        self.c = c
        self.cf = cf = c.CDLL("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
        self.sec = sec = c.CDLL("/System/Library/Frameworks/Security.framework/Security")
        ptr = c.c_void_p
        pointers = c.POINTER(ptr)

        def bind(fn, result, *args):
            fn.restype = result
            fn.argtypes = args

        bind(cf.CFStringCreateWithCString, ptr, ptr, c.c_char_p, c.c_uint32)
        bind(cf.CFDataCreate, ptr, ptr, c.c_char_p, c.c_long)
        bind(cf.CFDictionaryCreate, ptr, ptr, pointers, pointers, c.c_long, ptr, ptr)
        bind(cf.CFRelease, None, ptr)
        bind(cf.CFGetTypeID, c.c_ulong, ptr)
        bind(cf.CFDataGetTypeID, c.c_ulong)
        bind(cf.CFDataGetLength, c.c_long, ptr)
        bind(cf.CFDataGetBytePtr, ptr, ptr)
        bind(sec.SecItemAdd, c.c_int32, ptr, pointers)
        bind(sec.SecItemCopyMatching, c.c_int32, ptr, pointers)
        bind(sec.SecItemDelete, c.c_int32, ptr)

        self.keys = {key: ptr.in_dll(sec, "kSec" + key).value for key in (
            "Class", "ClassGenericPassword", "AttrService", "AttrAccount", "AttrSynchronizable",
            "AttrAccessible", "AttrAccessibleWhenUnlockedThisDeviceOnly", "ValueData",
            "ReturnAttributes", "ReturnData",
        )}
        self.yes = ptr.in_dll(cf, "kCFBooleanTrue").value
        self.no = ptr.in_dll(cf, "kCFBooleanFalse").value
        self.callbacks = tuple(c.addressof(c.c_byte.in_dll(cf, symbol)) for symbol in (
            "kCFTypeDictionaryKeyCallBacks", "kCFTypeDictionaryValueCallBacks"))
        if not (self.yes and self.no and all(self.keys.values())):
            raise Unavailable()

    def _query(self, stack, *, returning=None, value=None):
        cf, keys = self.cf, self.keys

        def own(obj):
            if not obj:
                raise Unavailable()
            stack.callback(cf.CFRelease, obj)
            return obj

        # A fixed service and account scope all requests, especially deletion.
        fields = {
            keys["Class"]: keys["ClassGenericPassword"],
            keys["AttrService"]: own(cf.CFStringCreateWithCString(None, _SERVICE, 0x08000100)),
            keys["AttrAccount"]: own(cf.CFStringCreateWithCString(None, _ACCOUNT, 0x08000100)),
            keys["AttrSynchronizable"]: self.no,
        }
        if returning:
            fields[keys[returning]] = self.yes
        if value is not None:
            raw = value.encode("ascii")
            fields[keys["AttrAccessible"]] = keys["AttrAccessibleWhenUnlockedThisDeviceOnly"]
            fields[keys["ValueData"]] = own(cf.CFDataCreate(None, raw, len(raw)))
        array = self.c.c_void_p * len(fields)
        return own(cf.CFDictionaryCreate(None, array(*fields), array(*fields.values()),
                                         len(fields), *self.callbacks))

    def _lookup(self, data):
        with ExitStack() as stack:
            query = self._query(stack, returning="ReturnData" if data else "ReturnAttributes")
            result = self.c.c_void_p()
            code = self.sec.SecItemCopyMatching(query, self.c.byref(result))
            if code == _NOT_FOUND:
                return None
            if code != 0 or not result.value:
                raise Unavailable()
            stack.callback(self.cf.CFRelease, result.value)
            if not data:
                return True
            if self.cf.CFGetTypeID(result) != self.cf.CFDataGetTypeID():
                raise Unavailable()
            size = self.cf.CFDataGetLength(result)
            address = self.cf.CFDataGetBytePtr(result)
            if not address or not 16 <= size <= 512:
                raise Unavailable()
            try:
                value = self.c.string_at(address, size).decode("ascii")
            except UnicodeError:
                raise Unavailable() from None
            if not tiktok.valid_session(value):
                raise Unavailable()
            return value

    def exists(self):
        return self._lookup(False) is True

    def load(self):
        return self._lookup(True)

    def save(self, value):
        if not tiktok.valid_session(value):
            raise Unavailable()
        with ExitStack() as stack:
            # Never overwrite another session. Forget the old item first.
            if self.sec.SecItemAdd(self._query(stack, value=value), None) != 0:
                raise Unavailable()

    def forget(self):
        with ExitStack() as stack:
            if self.sec.SecItemDelete(self._query(stack)) not in (0, _NOT_FOUND):
                raise Unavailable()
