"""端末の数だけ表示を増やしたrvizの設定を作る。"""
from __future__ import annotations

from pathlib import Path

import yaml

PER_DEVICE = "@DEVICE@"


def render(template: Path, devices: list[str], namespace_prefix: str) -> str:
    """ひな形のうち、名前に@DEVICE@が入った表示を、端末ごとに繰り返す。"""
    config = yaml.safe_load(template.read_text(encoding="utf-8"))
    manager = config["Visualization Manager"]
    displays = []
    for display in manager["Displays"]:
        if PER_DEVICE not in display["Name"]:
            displays.append(display)
            continue
        text = yaml.safe_dump(display, allow_unicode=True)
        for device in devices:
            filled = text.replace("@NAMESPACE@", f"{namespace_prefix}/{device}").replace(PER_DEVICE, device)
            displays.append(yaml.safe_load(filled))
    manager["Displays"] = displays
    return yaml.safe_dump(config, allow_unicode=True, sort_keys=False)
