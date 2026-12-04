"""rmw_zenoh_cppの通信仕様（キー、liveliness、attachment、GID）の解析。

仕様の説明と根拠は docs/protocol-notes.md を参照。ここにあるのは実キャプチャで
確かめたものだけ。
"""
from __future__ import annotations

import struct
from dataclasses import dataclass

import xxhash

LIVELINESS_PREFIX = "@ros2_lv"
GID_SIZE = 16
ATTACHMENT_SIZE = 8 + 8 + 1 + GID_SIZE


@dataclass(frozen=True)
class DataKey:
    domain_id: int
    topic: str
    type_name: str
    type_hash: str


@dataclass(frozen=True)
class Liveliness:
    domain_id: int
    session_id: str
    node_id: str
    entity_id: str
    kind: str  # NN / MP / MS / SS / SC
    enclave: str
    namespace: str
    node_name: str
    topic: str | None = None
    type_name: str | None = None
    type_hash: str | None = None
    qos: str | None = None


@dataclass(frozen=True)
class Attachment:
    sequence_number: int
    source_timestamp_ns: int
    gid: bytes


def _demangle(part: str) -> str:
    return part.replace("%", "/")


def parse_data_key(key: str) -> DataKey:
    parts = key.split("/")
    if len(parts) < 4 or not parts[0].isdigit() or not parts[-1].startswith("RIHS01_"):
        raise ValueError(f"rmw_zenohのトピックのキーではない: {key}")
    return DataKey(int(parts[0]), "/" + "/".join(parts[1:-2]), parts[-2], parts[-1])


def parse_liveliness(key: str) -> Liveliness:
    parts = key.split("/")
    if parts[0] != LIVELINESS_PREFIX or len(parts) < 9:
        raise ValueError(f"rmw_zenohのliveliness tokenではない: {key}")
    expected = 9 if parts[5] == "NN" else 13
    if len(parts) != expected:
        raise ValueError(f"要素数が{expected}ではない（{len(parts)}）: {key}")
    topic = (_demangle(parts[9]), *parts[10:13]) if expected == 13 else ()
    return Liveliness(
        int(parts[1]), *parts[2:6], _demangle(parts[6]), _demangle(parts[7]), parts[8], *topic)


def parse_attachment(raw: bytes) -> Attachment:
    if len(raw) != ATTACHMENT_SIZE or raw[16] != GID_SIZE:
        raise ValueError(f"attachmentの形が想定と違う（{len(raw)}バイト）: {raw.hex()}")
    seq, stamp = struct.unpack_from("<qq", raw)
    return Attachment(seq, stamp, raw[17:])


def gid_from_liveliness(key: str) -> bytes:
    """liveliness tokenのキー全体のXXH3-128。下位64bit、上位64bitの順にLEで並ぶ。"""
    return xxhash.xxh3_128(key.encode()).intdigest().to_bytes(GID_SIZE, "little")
