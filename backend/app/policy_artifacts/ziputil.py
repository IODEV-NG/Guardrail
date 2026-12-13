"""Minimal deterministic ZIP writer (STORE/DEFLATE, no extras, no ZIP64).

The producer uses it so every header field is pinned (date 1980-01-01, no
extra fields, attributes zero); the corpus generator uses the same writer to
inject exactly one defect per hostile vector.
"""

from __future__ import annotations

import struct
import zlib
from dataclasses import dataclass, field


def compress(data: bytes, method: int) -> bytes:
    if method == 8:
        compressor = zlib.compressobj(9, zlib.DEFLATED, -15)
        return compressor.compress(data) + compressor.flush()
    return data


@dataclass
class ZipEntrySpec:
    name: str
    data: bytes
    method: int = 8
    flags: int = 0
    extra: bytes = b""
    comment: bytes = b""
    external_attr: int = 0
    crc: int | None = None
    usize: int | None = None
    local_name: str | None = None
    raw_compressed: bytes | None = None


@dataclass
class RawZip:
    entries: list[ZipEntrySpec]
    archive_comment: bytes = b""
    trailing: bytes = b""
    cd_entry_count: int | None = None
    duplicates: list[int] = field(default_factory=list)


def write_zip(spec: RawZip) -> bytes:
    """A deliberately low-level ZIP writer so tests can inject single defects."""
    body = bytearray()
    central = bytearray()
    count = 0
    for index, entry in enumerate(spec.entries):
        for _ in range(1 + spec.duplicates.count(index)):
            compressed = (
                entry.raw_compressed
                if entry.raw_compressed is not None
                else compress(entry.data, entry.method)
            )
            crc = zlib.crc32(entry.data) if entry.crc is None else entry.crc
            usize = len(entry.data) if entry.usize is None else entry.usize
            name = entry.name.encode("ascii")
            local_name = (entry.local_name or entry.name).encode("ascii")
            offset = len(body)
            body += struct.pack(
                "<IHHHHHIIIHH",
                0x04034B50, 20, entry.flags, entry.method, 0, 0x21,
                crc, len(compressed), usize, len(local_name), len(entry.extra),
            )
            body += local_name + entry.extra + compressed
            central += struct.pack(
                "<IHHHHHHIIIHHHHHII",
                0x02014B50, 20, 20, entry.flags, entry.method, 0, 0x21,
                crc, len(compressed), usize, len(name), len(entry.extra), len(entry.comment),
                0, 0, entry.external_attr, offset,
            )
            central += name + entry.extra + entry.comment
            count += 1
    entries = count if spec.cd_entry_count is None else spec.cd_entry_count
    eocd = struct.pack(
        "<IHHHHIIH", 0x06054B50, 0, 0, entries, entries, len(central), len(body),
        len(spec.archive_comment),
    )
    return bytes(body + central + eocd + spec.archive_comment + spec.trailing)


