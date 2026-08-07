# Echo Dot 2 Test Scripts

This folder contains shell scripts that can be executed directly on a rooted Amazon Echo Dot 2 (biscuit) to interact with the device's native hardware, bypassing the Amazon Java framework.

## Setup

Before running these scripts, you must ensure they have execute permissions and that they are executed on the device (e.g. via `adb shell`). We recommend pushing them to a temporary directory on the device.

```bash
adb push soft-debloat.sh test_rgb.sh test_io.sh /data/local/tmp/
```

### Important: Run `soft-debloat.sh` First!
Before running any tests, you should run `soft-debloat.sh`. This kills the Amazon Java framework and services to ensure they don't interfere with our native I/O scripts.

```bash
adb shell sh /data/local/tmp/soft-debloat.sh
```

## Scripts Overview

### 1. `test_rgb.sh`
A simple loop script to test basic LED functionality. It continuously cycles the entire LED ring through Red, Green, Blue, and Off states.

**How it works:**
- Stops the `ledcontroller` system service to take exclusive control over the LEDs.
- Initializes the I2C LED current via `/sys/devices/soc/11007000.i2c/i2c-0/0-003f/led_current`.
- Writes hexadecimal strings representing RGB values into `/sys/devices/soc/11007000.i2c/i2c-0/0-003f/frame` to alter the LED colors.

**Usage:**
```bash
adb shell sh /data/local/tmp/test_rgb.sh
```
Press `Ctrl+C` to cancel.

### 2. `test_io.sh`
An interactive script that tests both the hardware buttons and the LEDs simultaneously. When you press a button on the Echo Dot, it plays a spinning circle animation using a color specific to that button.

**How it works:**
- Stops the entire Android framework (`stop` command) to prevent Amazon's `system_server` and Java apps from interfering with the hardware inputs.
- Uses the `getevent -lqc 1` command to listen for unbuffered button press events directly from `/dev/input/event1` (mtk-kpd) and `/dev/input/event2` (keys).
- Parses the physical key codes (e.g., `KEY_HELP`, `KEY_VOLUMEUP`) and loops through a sequence of hex strings sent to the `frame` I2C device to create a spinning circle animation.

**Usage:**
```bash
adb shell sh /data/local/tmp/test_io.sh
```
Once running, press the Action, Vol+, Vol-, or Mic Mute buttons to trigger the animations. Press `Ctrl+C` to exit.
