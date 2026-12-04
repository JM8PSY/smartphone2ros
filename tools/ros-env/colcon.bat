@echo off
rem ros2_wsをWindowsでビルドする。リポジトリの直下で、pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\colcon.bat
rem Visual Studio 2022（C++によるデスクトップ開発）が要る
setlocal
for /f "usebackq delims=" %%i in (`"%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VS=%%i"
if not defined VS (echo Visual StudioのC++コンパイラが見つからない & exit /b 1)
call "%VS%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
cd /d "%~dp0..\..\ros2_ws" || exit /b 1
colcon build --merge-install --event-handlers console_cohesion+ --cmake-args -G Ninja -DCMAKE_BUILD_TYPE=Release -DPython3_FIND_STRATEGY=LOCATION %*
