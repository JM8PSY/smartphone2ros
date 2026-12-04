"""CDRペイロードのうち、アラインメントのための詰め物（パディング）の位置を調べる。

rmw_zenoh_cpp（FastCDR）はパディングを初期化しないので、同じメッセージでもその部分の
バイトは毎回変わりうる。goldenとして比べるには、位置を特定してゼロに揃える必要がある。
"""
from __future__ import annotations

import struct

from rclpy.serialization import deserialize_message
from rosidl_runtime_py.convert import message_to_ordereddict

ENCAPSULATION_SIZE = 4
SEQUENCE_COUNT_SIZE = 4


def padding_offsets(payload: bytes, message_type: type) -> list[int]:
    """どのビットを反転しても、本物のデシリアライザの結果が変わらないバイトの位置を返す。

    1ビットだけでは足りない。文字列長は終端NULの分（+1）を減らしても同じ文字列に読まれる。
    """
    original = exact_value(payload, message_type)

    def same_after_flip(offset: int, bit: int) -> bool:
        flipped = bytearray(payload)
        flipped[offset] ^= 1 << bit
        try:
            return exact_value(bytes(flipped), message_type) == original
        except Exception:  # 長さやUTF-8が壊れて読めない = 意味のあるバイト
            return False

    offsets = [i for i in range(ENCAPSULATION_SIZE, len(payload))
               if all(same_after_flip(i, bit) for bit in range(8))]
    # CDRの末尾に詰め物は付かない。末尾まで続いていたら、最後の4バイトは空の配列の要素数
    # （増やしても、デシリアライザは残りが足りないことを黙って諦め、同じ空の結果を返す）
    if offsets and offsets[-1] == len(payload) - 1:
        offsets = offsets[:-SEQUENCE_COUNT_SIZE]
    return offsets


def exact_value(payload: bytes, message_type: type):
    """比較用の値。NaNは自分自身と等しくないので、浮動小数点数はビット列のまま比べる。"""
    def exact(value):
        if isinstance(value, float):
            return struct.pack("<d", value)
        if isinstance(value, dict):
            return {k: exact(v) for k, v in value.items()}
        if isinstance(value, (list, tuple)):
            return [exact(v) for v in value]
        return value
    return exact(message_to_ordereddict(deserialize_message(payload, message_type)))


def zero_padding(payload: bytes, offsets: list[int]) -> bytes:
    cleaned = bytearray(payload)
    for i in offsets:
        cleaned[i] = 0
    return bytes(cleaned)
