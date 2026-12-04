from phone_sensor_bringup.router_config import listen_endpoints


def test_listening_everywhere_already_includes_this_pc():
    assert listen_endpoints("tcp/[::]:7447") == ["tcp/[::]:7447"]
    assert listen_endpoints("tcp/[::]:7447, tcp/0.0.0.0:7447") == ["tcp/[::]:7447", "tcp/0.0.0.0:7447"]


def test_ros_nodes_on_this_pc_can_always_connect():
    # rmw_zenohのノードは、tcp/localhost:7447につなぎに来る
    assert listen_endpoints("tcp/100.64.0.1:7447") == ["tcp/100.64.0.1:7447", "tcp/127.0.0.1:7447"]


def test_nothing_is_added_twice():
    assert listen_endpoints("tcp/127.0.0.1:7447") == ["tcp/127.0.0.1:7447"]
    assert listen_endpoints("tcp/localhost:7447") == ["tcp/localhost:7447"]
