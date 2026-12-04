"""CDRペイロードのうち、アラインメントのための詰め物（パディング）の位置を調べる。

rmw_zenoh_cpp（FastCDR）はパディングを初期化しないので、同じメッセージでもその部分の
バイトは毎回変わりうる。goldenとして比べるには、位置を特定してゼロに揃える必要がある。
"""
from __future__ import annotations

from rclpy.serialization import deserialize_message

ENCAPSULATION_SIZE = 4


def padding_offsets(payload: bytes, message_type: type) -> list[int]:
    """どのビットを反転しても、本物のデシリアライザの結果が変わらないバイトの位置を返す。

    1ビットだけでは足りない。文字列長は終端NULの分（+1）を減らしても同じ文字列に読まれる。
    """
    original = deserialize_message(payload, message_type)

    def same_after_flip(offset: int, bit: int) -> bool:
        flipped = bytearray(payload)
        flipped[offset] ^= 1 << bit
        try:
            return deserialize_message(bytes(flipped), message_type) == original
        except Exception:  # 長さやUTF-8が壊れて読めない = 意味のあるバイト
            return False

    return [i for i in range(ENCAPSULATION_SIZE, len(payload))
            if all(same_after_flip(i, bit) for bit in range(8))]


def zero_padding(payload: bytes, offsets: list[int]) -> bytes:
    cleaned = bytearray(payload)
    for i in offsets:
        cleaned[i] = 0
    return bytes(cleaned)
