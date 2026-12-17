# Topics, frames, and settings

**English** | [日本語](topics.ja.md)

The default namespace is `/phone/<device name>` (e.g. `/phone/pixel7a`) and the node name is
`phone_sensor_node`. Names beginning with `/` sit outside the namespace. Frame IDs are prefixed with the
device name (e.g. `pixel7a_imu_link`).

## Published by the phone

| Topic | Type | Default rate | QoS | Default |
|---|---|---|---|---|
| `imu/data` | sensor_msgs/Imu (with orientation) | 200 Hz | SensorData | ON |
| `imu/data_raw` | sensor_msgs/Imu (no orientation; `orientation_covariance[0]` is -1) | 200 Hz | SensorData | ON |
| `mag` | sensor_msgs/MagneticField | 50 Hz | SensorData | ON |
| `pressure` | sensor_msgs/FluidPressure | 10 Hz | SensorData | ON |
| `illuminance` | sensor_msgs/Illuminance | 5 Hz | SensorData | ON |
| `gnss/fix` | sensor_msgs/NavSatFix | 1 Hz | SensorData | ON |
| `gnss/vel` | geometry_msgs/TwistWithCovarianceStamped | 1 Hz | SensorData | ON |
| `gnss/raw` | phone_sensor_msgs/GnssRaw | 1 Hz | SensorData | OFF |
| `camera/image_raw/compressed` | sensor_msgs/CompressedImage (JPEG) | 15 Hz | SensorData | ON |
| `camera/camera_info` | sensor_msgs/CameraInfo | same as the image | SensorData | ON |
| `arcore/pose` | geometry_msgs/PoseStamped | 30 Hz | SensorData | OFF |
| `arcore/odom` | nav_msgs/Odometry | 30 Hz | SensorData | OFF |
| `arcore/depth` | sensor_msgs/Image (16UC1, millimetres) | 10 Hz | SensorData | OFF |
| `arcore/camera_info` | sensor_msgs/CameraInfo (intrinsics of the depth image) | same as the depth image | SensorData | OFF |
| `ble/scan` | phone_sensor_msgs/BleScan | 1 Hz | default | OFF |
| `wifi/scan` | phone_sensor_msgs/WifiScan | when new results arrive | default | OFF |
| `serial/rx` | std_msgs/UInt8MultiArray | on arrival | default | OFF |
| `battery` | sensor_msgs/BatteryState | 1 Hz | default | ON |
| `/diagnostics` | diagnostic_msgs/DiagnosticArray | 1 Hz | default | ON |
| `/tf_static` | tf2_msgs/TFMessage | at startup | TRANSIENT_LOCAL | ON |
| `/tf` | tf2_msgs/TFMessage (`arcore_odom` → `base_link`) | 30 Hz | default | OFF |

"SensorData" QoS means BEST_EFFORT with depth 5; "default" means RELIABLE with depth 10. Subscribe to the
SensorData topics with BEST_EFFORT as well (`qos_profile_sensor_data` in rclpy). Under rmw_zenoh a RELIABLE
subscription does receive them, but that combination does not connect under other RMWs, so do not rely on it.

## Subscribed by the phone

| Topic | Type | Effect |
|---|---|---|
| `cmd/say` | std_msgs/String | Speaks the text. An empty string stops speech |
| `cmd/vibrate` | std_msgs/Int32 | Vibrates for that many milliseconds (max 10 s). Zero or less stops it |
| `cmd/torch` | std_msgs/Bool | Turns the flashlight on or off |
| `cmd/display` | std_msgs/String | Shows the text large on the app screen. An empty string clears it |
| `serial/tx` | std_msgs/UInt8MultiArray | Sends bytes to USB serial (when enabled in the settings) |

```bash
ros2 topic pub --once /phone/pixel7a/cmd/say std_msgs/msg/String "{data: Please charge me}"
```

## Coordinate frames (TF)

```
base_link ─ imu_link ─┬─ gnss_link
                      └─ camera_link ─ camera_optical_frame
arcore_odom ─ base_link   (when ARCore is enabled and TF publishing is on)
```

- `imu_link`: the Android device frame — x to the right of the screen, y up, z out of the screen toward
  you. Its mounting pose relative to `base_link` is set by the `mount` setting.
- `camera_link`: x forward out of the camera, y left, z up (REP-103). `camera_optical_frame` is x right in
  the image, y down, z into the scene. Images carry the latter as their `frame_id`.
- Images are sent in the orientation of the image sensor, so holding the phone in portrait gives a
  sideways image. The orientation is expressed by TF, not by rotating the pixels.
- The orientation in `imu/data` is ENU — x east, y north, z up, where north is **magnetic** north.
  The heading variance `orientation_covariance[8]` is taken from the device's own heading accuracy
  estimate when the square of that estimate exceeds the configured variance. Near a PC or metal, or before
  the magnetometer has been calibrated (move the phone in a figure-eight), the heading can be far from
  magnetic north: measured 55° off on a desk with a 118 µT field, where the device reported its accuracy as
  π/2 (±90°), giving a variance of 2.467 rad². π/2 appears to be the value the device uses when it does not
  know the heading at all. **Check this variance before using the heading.** Roll and pitch are unaffected
  by magnetic disturbance.
- `arcore_odom`: the origin is where ARCore started. z is opposite gravity, and x is the horizontal
  projection of the direction the rear camera faced at that moment.

## Units, timestamps, and unknown values

- Every timestamp (`header.stamp`) is the time the sensor measured, and by default it is expressed on the
  clock of the router host (the PC running `rmw_zenohd`). Even if the phone has never had network time and
  its clock is wrong (one test device was three years off), its messages carry the same time base as nodes
  on the PC. Measured over USB on a Pixel 7a, the round trip was 1–2 ms. Set `clockFromRouter` to false to
  use the phone's own clock instead.
- `/diagnostics` has a `<device>: clock` entry carrying which clock is in use (`source`), how far ahead of
  the PC the phone's clock is (`phone_ahead_ms`), and the round trip at the time of measurement
  (`round_trip_ms`). With the phone's own clock selected, an offset of 0.5 s or more raises a warning.
  So does failing to measure the router clock for 60 s.
- If several PCs with unsynchronized clocks attach to one router, the router clock is pulled toward the
  furthest-ahead one (up to 0.5 s). The app discards measurements taken during a transient pull, but
  settles onto the advanced clock if it persists. **Keep your PCs synchronized with NTP (chrony or similar).**
- The altitude in `gnss/fix` is height above the WGS84 ellipsoid, not above sea level. The covariance is
  computed from the 68% accuracy figure the device reports.
- `gnss/vel` is ground velocity with x east and y north. Vertical and angular components are not measured,
  so their variances are set large (1e6). The `frame_id` is `gnss_link`, but the values do not depend on
  device orientation. `robot_localization` treats `twist0` as body-frame velocity, so rotate it into the
  body frame before feeding it in rather than passing it straight through.
- An all-zero K in `camera_info` means the device has not been calibrated.
- With the camera `encoder` set to `auto`, JPEG is produced in hardware. It falls back to software when
  hardware cannot keep up, or when the requested size is unavailable in hardware while software can get
  closer to it (and software can keep up — roughly up to the pixel rate of 1280x720 at 30 Hz). The Pixel
  7a's main and front cameras cannot emit anything smaller than 1920x1080 in hardware, so 1280x720 and
  640x480 go through software (1280x720 at 30 Hz costs about one CPU core). Asking for 640x480 and getting
  1920x1440 multiplies traffic by about 30. The ultra-wide camera can do 1280x720 in hardware.
- While ARCore is not tracking (just after start, in the dark, or with no texture), `arcore/pose`,
  `arcore/odom`, and `arcore/depth` are not published, and `<device>: app` in `/diagnostics` warns with the
  reason. The `camera_link` TF appears only once tracking has been established. Images taken through ARCore
  lag Camera2 by about 100 ms more (about 230 ms measured on hardware).
- Fields in `battery` that the device does not report are NaN.

## Settings (the JSON passed by QR code or adb)

Only the keys present are changed (`phonectl.py start --reset` is the one exception: it starts from the
defaults). Example: `{"router":"tcp/192.168.1.10:7447","imu":{"rateHz":100},"gnss":{"enabled":false}}`

| Key | Default | Meaning |
|---|---|---|
| `router` | none | The zenoh router, as `tcp/<address>:7447` |
| `domainId` | 0 | Same value as `ROS_DOMAIN_ID` |
| `deviceName` | derived from the model | Used in the namespace and frame IDs. On a Windows PC (RoboStack) keep it to 12 characters or fewer, because long topic names crash rclpy there (section 9 of `protocol-notes.md`). If you set `namespace` explicitly, keep that to 19 characters or fewer |
| `namespace` | empty | Empty means `/phone/<deviceName>` |
| `clockFromRouter` | true | Express timestamps on the router (PC) clock. False uses the phone's clock |
| `autoStart` | false | Start publishing when the phone boots (and after the app is updated), without the app being opened. It waits for the phone to be unlocked, and a run started this way publishes no images and no GNSS until the app is opened once ([details](../README.md#running-in-the-background-and-starting-at-boot)) |
| `imu`, `mag`, `pressure`, `illuminance`, `gnss`, `battery`, `diagnostics`, `ble`, `wifi` | see the table above | `{"enabled": bool, "rateHz": number}` |
| `imuVariance` | | Variances for `orientation` (rad²), `angularVelocity`, and `linearAcceleration` |
| `gnssRaw` | false | Publish `gnss/raw` |
| `camera` | | `enabled`, `rateHz`, `lens` (`ultra_wide`, `main`, `front`), `width`, `height`, `jpegQuality`, `encoder` (`auto`, `hardware`, `software`), `calibration`, `pose` |
| `camera.calibration` | null | The calibration produced by `make_qr --calibration` |
| `camera.pose` | null | `camera_link` as seen from `imu_link`: `x`, `y`, `z` (m) and `roll`, `pitch`, `yaw` (degrees) |
| `arcore` | | `enabled`, `depthRateHz` (0 publishes nothing), `publishTf` |
| `commands` | true | Accept the `cmd/` topics. See [Security](../README.md#security) |
| `serial` | | `enabled`, `baudRate` |
| `mount` | identity | `imu_link` as seen from `base_link`. Same fields as `camera.pose` |
