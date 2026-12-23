"""Read one complete Coach export. Never hold the game file open between polls."""
from pathlib import Path
from zipfile import BadZipFile
import numpy as np

CHANNELS = "playable ore liquid friendly_core enemy_core built turret wall drill conveyor pipes power factory unit_factory extras".split()
ALIASES = {"fac": "factory", "friendly": "friendly_core", "enemy": "enemy_core"}


def read(path, flip=False):
    with path.open("rb") as stream:
        obj = np.load(stream, allow_pickle=False)
        if isinstance(obj, np.lib.npyio.NpzFile):
            with obj:
                arrays = {ALIASES.get(k, k): obj[k] for k in obj.files}
        else:
            arrays = {"tensor": obj}

    if "playable" not in arrays:
        if len(arrays) > 1:
            arrays = dict(zip(CHANNELS, arrays.values()))
        else:
            a = next(iter(arrays.values()))
            if a.ndim == 2:
                arrays = {"playable": a}
            elif a.ndim == 3:
                if a.shape[-1] not in (3, 6, 15) and a.shape[0] in (3, 6, 15):
                    a = np.moveaxis(a, 0, -1)
                if not 3 <= a.shape[-1] <= 20:
                    raise ValueError("Unexpected channel count")
                keys = ["playable", "ore", "factory"] if a.shape[-1] == 3 else CHANNELS
                arrays = dict(zip(keys, np.moveaxis(a, -1, 0)))
            else:
                raise ValueError("Expected a map tensor")
    size = arrays["playable"].shape
    if len(size) != 2 or not all(size):
        raise ValueError("Invalid map dimensions")
    result = {}
    for key in CHANNELS:
        if key in arrays:
            a = arrays[key]
            if a.shape != size or a.dtype.kind not in "biuf":
                raise ValueError("Invalid channel " + key)
            result[key] = a[::-1] if flip else a
    return result


class Watcher:
    def __init__(self, args):
        self.path = Path(args.file)
        self.flip = args.no_flip  # raw array row zero displayed at the bottom
        self.signature = self.data = self.timestamp = None
        self.error = ""

    def update(self):
        try:
            s = self.path.stat()
            signature = s.st_mtime_ns, s.st_size, s.st_ino
            if signature == self.signature:
                self.error = ""
                return False
            data = read(self.path, self.flip)
        except (OSError, EOFError, ValueError, BadZipFile, StopIteration, KeyError) as exc:
            self.error = "Waiting for export" if isinstance(exc, FileNotFoundError) else "Retrying export"
            return False
        self.signature, self.timestamp, self.error = signature, s.st_mtime, ""
        if self.data is not None and data.keys() == self.data.keys() and all(
                np.array_equal(a, self.data[k]) for k, a in data.items()):
            return False
        self.data = data
        return True
