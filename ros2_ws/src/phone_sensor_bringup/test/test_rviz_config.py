from pathlib import Path

import yaml

from phone_sensor_bringup.rviz_config import render

TEMPLATE = Path(__file__).parents[1] / "rviz/phones.rviz"


def displays(devices):
    config = yaml.safe_load(render(TEMPLATE, devices, "/phone"))
    return config["Visualization Manager"]["Displays"]


def test_every_device_gets_its_own_image():
    topics = [d["Topic"]["Value"] for d in displays(["a", "b"]) if d["Class"] == "rviz_default_plugins/Image"]
    assert topics == ["/phone/a/camera/image_raw/compressed", "/phone/b/camera/image_raw/compressed"]


def test_shared_displays_are_not_repeated():
    classes = [d["Class"] for d in displays(["a", "b", "c"])]
    assert classes.count("rviz_default_plugins/TF") == 1
    assert "@" not in render(TEMPLATE, ["a"], "/phone")
