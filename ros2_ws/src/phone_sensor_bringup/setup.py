from glob import glob

from setuptools import find_packages, setup

package_name = "phone_sensor_bringup"

setup(
    name=package_name,
    version="0.1.0",
    packages=find_packages(exclude=["test"]),
    data_files=[
        ("share/ament_index/resource_index/packages", [f"resource/{package_name}"]),
        (f"share/{package_name}", ["package.xml"]),
        (f"share/{package_name}/launch", glob("launch/*.launch.py")),
        (f"share/{package_name}/rviz", glob("rviz/*.rviz")),
    ],
    install_requires=["setuptools"],
    zip_safe=True,
    maintainer="phone-ros2-sensor developers",
    maintainer_email="noreply@example.com",
    description="スマホのセンサノードをPCで受けるためのlaunch、rviz設定、QRコード作成、計測",
    license="Apache-2.0",
    entry_points={
        "console_scripts": [
            "measure = phone_sensor_bringup.measure:main",
            "make_qr = phone_sensor_bringup.make_qr:main",
            "soak = phone_sensor_bringup.soak:main",
            "orientation_tf = phone_sensor_bringup.orientation_tf:main",
            "attitude = phone_sensor_bringup.attitude:main",
        ],
    },
)
