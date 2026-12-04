"""本物のzenohセッション同士をlocalhostでつないで、記録内容を確かめる（ROSは不要）。"""
import socket
import time

import pytest
import zenoh

import sniff


@pytest.fixture
def hub():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        endpoint = f"tcp/127.0.0.1:{s.getsockname()[1]}"
    config = zenoh.Config()
    config.insert_json5("mode", '"router"')
    config.insert_json5("listen/endpoints", f'["{endpoint}"]')
    config.insert_json5("scouting/multicast/enabled", "false")
    with zenoh.open(config) as session:
        yield session, endpoint


def wait_for(records, count, timeout=5.0):
    deadline = time.monotonic() + timeout
    while len(records) < count and time.monotonic() < deadline:
        time.sleep(0.02)
    return records


def test_data_sample_is_recorded_byte_for_byte(hub):
    session, endpoint = hub
    records = []
    with sniff.open_session(endpoint) as client:
        sniff.subscribe(client, records.append)
        time.sleep(0.5)
        session.put("0/chatter/T/RIHS01_x", b"\x00\x01\x00\x00\xff", attachment=b"\x01\x02")
        wait_for(records, 1)
    assert [(r["source"], r["kind"], r["key"], r["payload"], r["attachment"]) for r in records] == [
        ("data", "PUT", "0/chatter/T/RIHS01_x", "00010000ff", "0102")]


def test_token_declared_before_the_sniffer_starts_is_recorded_and_so_is_its_removal(hub):
    session, endpoint = hub
    key = "@ros2_lv/0/abc/0/0/NN/%/%/talker"
    token = session.liveliness().declare_token(key)
    records = []
    with sniff.open_session(endpoint) as client:
        sniff.subscribe(client, records.append)
        wait_for(records, 1)
        token.undeclare()
        wait_for(records, 2)
    assert [(r["source"], r["kind"], r["key"]) for r in records] == [
        ("liveliness", "PUT", key), ("liveliness", "DELETE", key)]


def test_advanced_publisher_token_is_recorded(hub):
    # `@`で始まる要素は`**`に一致しないので、専用の購読が要る
    session, endpoint = hub
    key = "0/tf_static/T/RIHS01_x/@adv/pub/abc/1/_"
    records = []
    with sniff.open_session(endpoint) as client:
        sniff.subscribe(client, records.append)
        with session.liveliness().declare_token(key):
            wait_for(records, 1)
    assert records[0]["source"] == "liveliness" and records[0]["key"] == key
