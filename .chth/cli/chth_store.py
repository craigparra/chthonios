"""Private CLI files, advisory locks and opaque credential records."""
import contextlib
import hashlib
import os
from pathlib import Path
import stat
import subprocess
import tempfile

from chth_native import native_store


class StorageError(OSError):
    pass


def _windows_private(path):
    # Check the owner and the entire DACL, including inherited grants.
    check = """
    $ErrorActionPreference = 'Stop'
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl = Get-Acl -LiteralPath $env:CHTH_CHECK_PATH
    if ($acl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $sid) {exit 1}
    $rules = $acl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])
    if (!$rules.Count) {exit 1}
    foreach ($rule in $rules) {
        if ($rule.AccessControlType -eq 'Allow' -and
            $rule.IdentityReference.Value -notin @($sid.Value,'S-1-5-18','S-1-5-32-544')) {exit 1}
    }
    """
    powershell = Path(os.environ["SystemRoot"]) / "System32/WindowsPowerShell/v1.0/powershell.exe"
    result = subprocess.run([str(powershell), "-NoProfile", "-NonInteractive", "-Command", check],
                            env=dict(os.environ, CHTH_CHECK_PATH=str(path)),
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return result.returncode == 0


def _check(path, info, directory=False):
    if not (stat.S_ISDIR if directory else stat.S_ISREG)(info.st_mode):
        raise StorageError("Expected a private directory or regular file")
    if not directory and info.st_nlink != 1:
        raise StorageError("Refusing linked CLI file")
    if os.name == "nt":
        private = not (info.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT) and _windows_private(path)
    else:
        private = (info.st_uid == os.geteuid() and
                   stat.S_IMODE(info.st_mode) == (0o700 if directory else 0o600))
    if not private:
        raise StorageError("CLI storage requires owner-only access (0700 directory, 0600 files)")


def _check_home(home):
    if ".." in home.parts:
        raise StorageError("Use a CLI home without parent traversal")
    for parent in reversed(home.absolute().parents):
        try:
            info = parent.lstat()
        except FileNotFoundError:
            break
        if os.name == "nt":
            unsafe = info.st_file_attributes & stat.FILE_ATTRIBUTE_REPARSE_POINT
        else:
            # macOS supplies root-owned /tmp and /var links to /private.
            system_link = parent in (Path("/tmp"), Path("/var")) and info.st_uid == 0
            if system_link and stat.S_ISLNK(info.st_mode):
                info = parent.stat()
            unsafe = (not stat.S_ISDIR(info.st_mode) or info.st_uid not in (0, os.geteuid())
                      or (info.st_mode & 0o022 and not info.st_mode & stat.S_ISVTX))
        if unsafe:
            raise StorageError("Unsafe CLI home path")
    home.mkdir(mode=0o700, exist_ok=True, parents=True)
    _check(home, home.lstat(), directory=True)


class CredentialStore:
    """Callers hold locked(binding) across reread, refresh and replacement."""

    def __init__(self, home: Path, file_store=False):
        self.home = home
        _check_home(home)
        self.native = None
        if not file_store:
            # Native services are shared across homes, but refresh locks are local.
            self._namespace = os.fsencode(home.resolve(strict=True)) + b"\0"
            try:
                self.native = native_store()
            except (OSError, AttributeError, subprocess.SubprocessError):
                raise StorageError("Native credential store unavailable. Unlock it or explicitly "
                                   "use --file-store for private plaintext storage.") from None

    def _native_id(self, key):
        return hashlib.sha256(self._namespace + key.encode()).hexdigest()

    def _path(self, key, suffix=".json"):
        _check_home(self.home)
        path = self.home / (hashlib.sha256(key.encode()).hexdigest() + suffix)
        try:
            info = path.lstat()
        except FileNotFoundError:
            return path
        _check(path, info)
        return path

    def _open(self, path, flags):
        fd = os.open(path, flags | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_BINARY", 0), 0o600)
        try:
            _check(path, os.fstat(fd))
            return fd
        except BaseException:
            os.close(fd)
            raise

    def read(self, key: str):
        if self.native:
            return self.native.read(self._native_id(key))
        path = self._path(key)
        try:
            fd = self._open(path, os.O_RDONLY)
        except FileNotFoundError:
            return None
        with os.fdopen(fd, "rb") as file:
            return file.read()

    def replace(self, key: str, value: bytes) -> None:
        if self.native:
            return self.native.replace(self._native_id(key), value)
        path = self._path(key)
        fd, temp = tempfile.mkstemp(dir=self.home)
        try:
            with os.fdopen(fd, "wb") as file:
                _check(temp, os.fstat(fd))
                file.write(value)
                file.flush()
                os.fsync(fd)
            os.replace(temp, path)
        finally:
            Path(temp).unlink(missing_ok=True)

    def delete(self, key: str) -> None:
        if self.native:
            return self.native.delete(self._native_id(key))
        self._path(key).unlink(missing_ok=True)

    @contextlib.contextmanager
    def locked(self, key: str):
        path = self._path(key, ".lock")
        with os.fdopen(self._open(path, os.O_RDWR | os.O_CREAT), "r+b") as lock:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(lock.fileno(), msvcrt.LK_LOCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX)
            yield
