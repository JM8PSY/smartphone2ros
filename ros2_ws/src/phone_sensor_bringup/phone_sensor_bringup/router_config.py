"""Zenohルータの待ち受けの設定。"""
from __future__ import annotations

# このPCのROSノードからの接続（tcp/localhost:7447）も受ける書き方
_INCLUDES_THIS_PC = ("[::]", "0.0.0.0", "127.0.0.1", "localhost", "[::1]")
_THIS_PC = "tcp/127.0.0.1:7447"


def listen_endpoints(text: str) -> list[str]:
    """カンマで区切ったアドレスを分ける。特定のアドレスだけのときは、このPCからの接続も受けるようにする。"""
    endpoints = [e.strip() for e in text.split(",") if e.strip()]
    if not any(host in endpoint for endpoint in endpoints for host in _INCLUDES_THIS_PC):
        endpoints.append(_THIS_PC)
    return endpoints
