"""The real file system, as used by the command line."""

import os


class RealFileSystem:
    def is_dir(self, path: str) -> bool:
        # os.path.isdir would report permission errors as "does not exist".
        try:
            os.stat(path)
        except (FileNotFoundError, NotADirectoryError):
            return False
        return os.path.isdir(path)

    def read_bytes(self, path: str) -> bytes:
        with open(path, "rb") as handle:
            return handle.read()

    def list_files(self, path: str) -> list[str]:
        with os.scandir(path) as entries:
            return [e.name for e in entries if e.is_file(follow_symlinks=False)]

    def exists(self, path: str) -> bool:
        return os.path.lexists(path)

    def make_dir(self, path: str) -> None:
        os.makedirs(path, exist_ok=True)

    def move(self, source: str, target: str) -> None:
        # link() fails atomically if the target exists; rename() would replace it.
        try:
            os.link(source, target, follow_symlinks=False)
        except FileExistsError:
            raise
        except OSError:
            # Hard links are unsupported or forbidden here.
            if os.path.lexists(target):
                raise FileExistsError(target) from None
            os.rename(source, target)
            return
        try:
            os.unlink(source)
        except OSError:
            os.unlink(target)
            raise

    def remove(self, path: str) -> None:
        os.unlink(path)

    def append(self, path: str, data: bytes) -> None:
        with open(path, "ab") as handle:
            handle.write(data)
