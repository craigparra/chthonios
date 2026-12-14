"""Platform credential adapters. Only opaque identifiers cross process arguments."""
import base64
import ctypes as c
import secrets
import subprocess
import sys


class SecretService:
    def _call(self, action, key, value=None):
        label = ["--label=Chthonios CLI"] if action == "store" else []
        result = subprocess.run(["secret-tool", action, *label, "application", "chth", "binding", key],
                                input=value, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                timeout=30)
        if result.returncode == 1 and action != "store" and not result.stderr:
            return None
        if result.returncode:
            raise OSError("Secret Service unavailable")
        return result.stdout

    def read(self, key):
        data = self._call("lookup", key)
        if data is not None:
            return base64.b64decode(data.strip(), validate=True)

    def replace(self, key, value):
        self._call("store", key, base64.b64encode(value))

    def delete(self, key):
        self._call("clear", key)


class Keychain:
    """Use Security.framework directly because security(1) expects a password argument."""

    service = b"org.chthonios.chth"

    def __init__(self):
        self.api = c.CDLL("/System/Library/Frameworks/Security.framework/Security")
        self.release = c.CDLL("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation").CFRelease
        self.release.restype = None

    @staticmethod
    def _check(status):
        if status:
            raise OSError("Keychain operation failed")

    def _find(self, key, length=None, data=None):
        item = c.c_void_p()
        status = self.api.SecKeychainFindGenericPassword(
            None, len(self.service), self.service, len(key), key.encode("ascii"),
            length, data, c.byref(item))
        if status == -25300:  # errSecItemNotFound
            return None
        self._check(status)
        return item

    def read(self, key):
        size, data = c.c_uint32(), c.c_void_p()
        item = self._find(key, c.byref(size), c.byref(data))
        if item:
            try:
                return c.string_at(data, size.value)
            finally:
                self.api.SecKeychainItemFreeContent(None, data)
                self.release(item)

    def replace(self, key, value):
        item = self._find(key)
        if item:
            try:
                self._check(self.api.SecKeychainItemModifyAttributesAndData(item, None, len(value), value))
            finally:
                self.release(item)
        else:
            self._check(self.api.SecKeychainAddGenericPassword(
                None, len(self.service), self.service, len(key), key.encode("ascii"),
                len(value), value, None))

    def delete(self, key):
        item = self._find(key)
        if item:
            try:
                self._check(self.api.SecKeychainItemDelete(item))
            finally:
                self.release(item)


class CredentialManager:
    class Credential(c.Structure):
        _fields_ = [
            ("flags", c.c_uint32), ("type", c.c_uint32), ("target", c.c_wchar_p),
            ("comment", c.c_wchar_p), ("last_written", c.c_uint32 * 2),
            ("size", c.c_uint32), ("blob", c.c_void_p), ("persist", c.c_uint32),
            ("count", c.c_uint32), ("attributes", c.c_void_p), ("alias", c.c_wchar_p),
            ("username", c.c_wchar_p),
        ]

    def __init__(self):
        self.api = c.WinDLL("Advapi32", use_last_error=True)
        self.api.CredFree.restype = None

    @staticmethod
    def _check(found):
        if not found and c.get_last_error() != 1168:  # ERROR_NOT_FOUND
            raise OSError("Credential Manager unavailable")
        return found

    def read(self, key):
        entry = c.POINTER(self.Credential)()
        if self._check(self.api.CredReadW("chth/" + key, 1, 0, c.byref(entry))):
            try:
                return c.string_at(entry.contents.blob, entry.contents.size)
            finally:
                self.api.CredFree(entry)

    def replace(self, key, value):
        blob = c.create_string_buffer(value)
        entry = self.Credential(type=1, target="chth/" + key, persist=2, username="chth",
                                size=len(value), blob=c.addressof(blob))
        if not self.api.CredWriteW(c.byref(entry), 0):
            raise OSError("Credential Manager write failed")

    def delete(self, key):
        self._check(self.api.CredDeleteW("chth/" + key, 1, 0))


def native_store():
    if sys.platform == "darwin":
        backend = Keychain()
    elif sys.platform == "win32":
        backend = CredentialManager()
    elif sys.platform.startswith("linux"):
        backend = SecretService()
    else:
        raise OSError("Unsupported credential service")
    # A helper binary can exist even when the service is locked or offline.
    key = "probe-" + secrets.token_hex(16)
    backend.replace(key, b"probe")
    try:
        if backend.read(key) != b"probe":
            raise OSError("Credential service is not readable")
    finally:
        backend.delete(key)
    return backend
