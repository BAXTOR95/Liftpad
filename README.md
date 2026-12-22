# Liftpad 0.1.0

Liftpad is a native Kotlin app for checking a DualSense layout with a WiFiUFO drone that uses the 14-byte RCFPVPro protocol. It starts in **Preview** every time. Use this build only for offline testing and propeller-free bench work. It has no verified takeoff, landing, motor cut, or airborne failsafe.

## First test with the drone off

1. Install the included debug build separately or run the app from Android Studio. If you build locally you may need to uninstall the downloaded build first because the debug signing keys will differ.
2. Pair your controller in Android Bluetooth settings. With the controller off and unplugged, hold Create and PS until the light flashes, then select it on your phone. See [Sony's pairing guide](https://www.playstation.com/en-us/support/hardware/pair-dualsense-controller-bluetooth/).
3. Open Liftpad. Move a stick and release it. Your controller name should replace “Move a stick to connect.” The circles and trigger rails show raw input. Without a gamepad you can drag them to preview one control at a time.
4. Check the following in **Preview**. No network sockets open in this mode. The percentages are requested motion after tuning, not measured speed or altitude.

| DualSense control | What to check |
| --- | --- |
| Left stick forward / back | Forward goes positive / negative |
| Left stick right / left | Strafe goes positive / negative |
| Right stick right / left | Turn goes positive / negative |
| Right stick up / down | The dot moves, but no flight channel changes |
| R2 / L2 | Altitude goes positive / negative. Partial presses change it gradually |
| Both triggers equally | Altitude returns to zero |
| Release all controls | All four readings return to zero |

The default is 30% per axis, with a 10% stick dead zone and 4% trigger dead zone. **Tune** saves individual rates and the stick dead zone. These values are design choices. The 30% label in the stock app does not prove the exact response curve. A and B are capped at 42 counts from center in the preview to stay within the observed range. The two vertical fields can be swapped in Tune. Do not infer physical direction from the display.

## Optional Wi-Fi bench test

**Never fit the propellers during this test.** With the battery disconnected, remove all four propellers and keep track of their original locations. Keep fingers clear of the motor shafts. See the [motor test safety guidance](https://docs.qgroundcontrol.com/master/en/qgc-user-guide/setup_view/motors.html).

1. Close RCFPVPro fully so the two local UDP ports are free. Turn the original remote off. Power the drone on a level bench, connect the phone to the drone Wi-Fi and keep the connection even though Android reports no internet. Do not run a VPN packet capture during this test.
2. Select **Bench test** and read the prompts. Confirm the propellers are off. Leave **Allow limited stick output with R1** unchecked. Start the test. After the single startup packet, all controls stay centered. Even centered packets can affect the drone's state.
3. Watch the status. “Sent” counts local control sends. “RX” counts datagrams from the drone address on port 7070. “Frames” counts decoded JPEGs. A rising sent count alone cannot establish delivery. Zero RX does not prove that controls failed. If a picture appears, stale frames disappear after 600 ms. No video is stored.
4. Tap **Stop test**. Circle also ends the session on a recognized controller. The app attempts three final neutral packets and closes both sockets. Neither action guarantees that the motors stop. Disconnect the battery. Record the final counts and any LED changes.
5. An optional separate test allows small physical controller inputs. Only enable it after checking neutral with all propellers still removed. Center both sticks, release the triggers, press R1 and wait for “Limited output.” Immediately move one axis gently, then let go of R1. The sender permits at most 12 counts either side of 128 for up to two seconds per press. It centers earlier if Android stops reporting changes for 400 ms, which can happen while holding a steady input. Release R1 and re-center before another test. Touch preview cannot drive the drone.

Sessions end after 30 seconds, on detected controller removal, Wi-Fi change, focus loss, timing trouble or a send error. A socket cannot ensure the drone receives a neutral command after radio loss. Centering cannot ensure braking, position hold, or a specific motor response. There is no automatic reconnect. Leave the drone grounded until the meanings of the vertical fields, action flags and loss-of-signal behavior are independently established.

## Build and tests

Open this directory in Android Studio with JDK 17, Android SDK Platform 35 and Build Tools 35.0.0. Allow Gradle to download dependencies. No API key or phone pairing is needed to build.

On Windows, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. On macOS or Linux, run `./gradlew :app:assembleDebug :app:testDebugUnitTest`. The APK appears in `app/build/outputs/apk/debug/`. Gradle 8.11.1, AGP 8.9.2, Kotlin 2.1.10, minSdk 26, targetSdk 35. Sony lists Android 12 or newer for DualSense support.

Tests cover the packet format, malformed frames, independent controls, dead zones, proportional trigger mixing, bounded output, timeout and release behavior, camera fragment handling and Android UI behavior. The optional capture test reads the original PCAPdroid files from an absolute directory specified by the environment variable `LIFTPAD_CAPTURES`. The test skips if the variable is unset. Raw captures stay out of the project. To save Robolectric renders set `LIFTPAD_SCREENSHOTS` to an existing directory before running tests with `--rerun-tasks`.

## What the captures establish

Both recordings contain one seven-byte startup message from UDP 7070 and a stream of 14-byte controls from UDP 7060 to 192.168.28.1 port 7080. The app targets a 40 ms interval. It selects a Wi-Fi network with an IPv4 address on 192.168.28.0/24 and gateway 192.168.28.1, then binds each socket to that network and address. It does not request location or inspect SSIDs. Confirm the network by hand. The address checks alone cannot authenticate a device.

The four bytes at zero-based offsets 6 through 9 are called A, B, C and D. All four initially centered at 128 in the ordered recording. Assuming the requested sequence, A follows right stick horizontal, B left stick vertical, C right stick vertical and D left stick horizontal in the stock app. Liftpad maps these to strafe, height, forward and turn by default. Earlier assumptions about which vertical field means height conflict with this observation. The sender never sets the action byte at offset 10. The packet XOR at offset 11 covers offsets 6 through 10.

| Capture | Control frames | Checksum exceptions | Ordinary frames reproduced byte for byte |
| --- | ---: | ---: | ---: |
| First | 1,761 | 3 | 1,604 |
| Ordered | 2,658 | 0 | 2,408 |

An ordinary frame has a zero action byte and a matching checksum. The other valid frames have action flags. The tests check their integrity without replaying the actions. Both recordings lack inbound camera packets. An experimental receiver accepts in-order JPEG fragments with a four-byte header on port 7070, based on the format described by [e88pilot](https://github.com/Volonid/e88pilot). That project uses a different control frame length. Video support remains unverified for this unit. The reference to the game concerns the control layout only.

## Source map

All production Kotlin files are under `app/src/main/java/io/baxtor/liftpad/`.

* `AndroidPad.kt` reads Android axes with alternate mappings for right stick and analog triggers.
* `Controls.kt` contains the mixer, frame encoder and output gate.
* `BenchLink.kt` owns the two Wi-Fi sockets, timer, sender and receiver threads.
* `Camera.kt` handles bounded JPEG assembly with gap and timeout checks.
* `MainActivity.kt` and `Panel.kt` implement the Android UI, device changes and lifecycle handling.

The app uses only the Android network state and internet permissions. No analytics, accounts, server, location permission, or device firmware changes are required.
