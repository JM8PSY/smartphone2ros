@echo off
rem ビルドしたros2_wsを読み込んでから、渡されたコマンドを実行する（Windows用）
rem 例: pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\ws.bat ros2 launch phone_sensor_bringup phones.launch.py
if not exist "%~dp0..\..\ros2_ws\install\local_setup.bat" (echo 先にtools\ros-env\colcon.batでビルドする & exit /b 1)
call "%~dp0..\..\ros2_ws\install\local_setup.bat"
%*
