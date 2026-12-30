"""The real file system, as used by ``app.core``."""

import os


class RealFileSystem:
    def read_bytes(self, path: str) -> bytes:
        with open(path, "rb") as file:
            return file.read()

    def list_files(self, path: str) -> list[str]:
        with os.scandir(path) as entries:
            return [e.name for e in entries if e.is_file(follow_symlinks=False)]

    def exists(self, path: str) -> bool:
        return os.path.lexists(path)

    def is_dir(self, path: str) -> bool:
        return os.path.isdir(path)

    def make_dir(self, path: str) -> None:
        os.makedirs(path, exist_ok=True)

    def move(self, source: str, target: str) -> None:
        # The caller picks a free target; rename alone would overwrite.
        os.rename(source, target)

    def remove(self, path: str) -> None:
        os.remove(path)

    def append(self, path: str, data: bytes) -> None:
        with open(path, "ab") as file:
            file.write(data)
