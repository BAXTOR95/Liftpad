# Liftpad Lab 0.3.1

Liftpad Lab is a native Android app for testing the WiFiUFO camera connection and a DualSense control layout. The supplied APK updates **Liftpad Lab 0.3.0** or 0.2.0. These releases use the same application ID (`io.baxtor.liftpad.lab`) and signing certificate. Android should offer an update. You can leave Lab installed. Liftpad 0.1.0 is a separate app with separate tuning settings. Copy any desired values from Tune before removing 0.1.0. The new APK keeps the Lab name so you can tell the installations apart.

This is a debug build for offline use and bench testing with all propellers removed. Keep the drone grounded. Takeoff, landing, emergency stop and behavior after signal loss are unverified.

## Live view

1. With the battery disconnected, remove all four propellers. Keep the original remote off. Put the drone on a level surface and keep clear of its motors.
2. Close the other drone apps and PCAPdroid. Power the drone on. Join its Wi-Fi network and keep the connection when Android reports no internet.
3. Open **Camera check**. Confirm the propellers are off, then tap **Live view**. A controller is optional. The app sends one camera startup request, then only listens. It sends no flight commands and collects no exportable sample in this mode.
4. The image starts turned 180° for this camera. Tap **Rotate 180°** to change it. Liftpad remembers this setting for Live view, Camera check and the bench preview. Rotate your phone for a larger view. The badge indicates whether the image is current. If 600 ms pass without a fresh decoded image, the picture clears. Incoming video can be intermittent. Never use this feed for flight.
5. Tap **Stop view** and disconnect the drone battery. The viewer also stops when the app loses focus, the Wi-Fi network changes, or ten seconds elapse without a packet from the drone.

## Optional 10 second diagnostic check

Use **Camera check** on the main screen for this test. No controller or packet capture app is needed.

1. With the battery disconnected, remove all four propellers. Keep the original remote off. Place the drone on a level surface facing a blank wall. Keep clear of the motors.
2. Close RCFPVPro, any active PCAPdroid capture, and the original Liftpad. Power on the drone. Join its Wi-Fi and stay connected when Android reports no internet.
3. In Liftpad Lab, tap **Camera check**, confirm the propellers are off and tap **Start check**. Keep the screen in the foreground for up to ten seconds. The app sends one startup request. This screen never opens the control socket or sends stick, motor or takeoff commands.
4. Once the check ends, disconnect the drone battery. With at least one incoming packet, tap **Save ZIP** and choose a local folder in the Android file picker. The default filename is `Liftpad-camera.zip`. A sample is useful even when Frames reads zero. If Packets stays at zero, take a screenshot of the message. No file is needed in that case.
5. Treat the ZIP as camera footage. Avoid filming anyone or anything private. The screen holds one sample in RAM until you clear it or leave. Save it before closing the screen. Android may reclaim the app in the background. Liftpad does not automatically share the file. Clearing the sample leaves the exported ZIP in the folder you chose.

![Camera check before recording](docs/camera.png)

### Reading the results

Packets counts UDP datagrams from the expected drone address on local port 7070. Avg KiB/s uses payload bytes divided by elapsed time. The graph shows relative bytes in 250 ms intervals. Frames counts actual successful image decodes. Format hints use byte patterns and can be wrong. The preview tries complete JPEG payloads and ordered four-byte header fragments, including alternative type bytes and sequence numbers starting at zero or one. A camera response does not establish that the drone understands flight commands.

The camera check stops on request, loss of focus, network change, a socket error, or the first of ten seconds, 4,096 datagrams and 6 MiB of payload. Packets are saved whole. The ZIP contains `summary.json`, `packets.csv`, `payloads.bin` and `README.txt`. The CSV records relative microseconds, source port, payload offset, byte length and possible JPEG marker locations. Only incoming payload bytes go into the binary file. It is not a system traffic capture. A cloud folder in Android's file picker can sync any file you choose to save there.

## Controller preview with the drone off

1. Install the included debug build separately or run the app from Android Studio. If you build locally you may need to uninstall the downloaded build first because the debug signing keys will differ.
2. Pair your controller in Android Bluetooth settings. With the controller off and unplugged, hold Create and PS until the light flashes, then select it on your phone. See [Sony's pairing guide](https://www.playstation.com/en-us/support/hardware/pair-dualsense-controller-bluetooth/).
3. Open Liftpad Lab. Move a stick and release it. Your controller name should replace “Move a stick to connect.” The circles and trigger rails show raw input. Without a gamepad you can drag them to preview one control at a time.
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
3. Watch the status. “Sent” counts local control sends. “RX” counts datagrams from the drone address on port 7070. “Frames” counts decoded JPEGs. A rising sent count alone cannot establish delivery. Zero RX does not prove that controls failed. If a picture appears, stale frames disappear after 600 ms. Bench mode does not record packets. Use Camera check for an export.
4. Tap **Stop test**. Circle also ends the session on a recognized controller. The app attempts three final neutral packets and closes both sockets. Neither action guarantees that the motors stop. Disconnect the battery. Record the final counts and any LED changes.
5. An optional separate test allows small physical controller inputs. Only enable it after checking neutral with all propellers still removed. Center both sticks, release the triggers, press R1 and wait for “Limited output.” Immediately move one axis gently, then let go of R1. The sender permits at most 12 counts either side of 128 for up to two seconds per press. It centers earlier if Android stops reporting changes for 400 ms, which can happen while holding a steady input. Release R1 and re-center before another test. Touch preview cannot drive the drone.

Sessions end after 30 seconds, on detected controller removal, Wi-Fi change, focus loss, timing trouble or a send error. A socket cannot ensure the drone receives a neutral command after radio loss. Centering cannot ensure braking, position hold, or a specific motor response. There is no automatic reconnect. Leave the drone grounded until the meanings of the vertical fields, action flags and loss-of-signal behavior are independently established.

## Build and tests

Open this directory in Android Studio with JDK 17, Android SDK Platform 35 and Build Tools 35.0.0. Allow Gradle to download dependencies. No API key or phone pairing is needed to build.

On Windows, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. On macOS or Linux, run `./gradlew :app:assembleDebug :app:testDebugUnitTest`. The APK appears in `app/build/outputs/apk/debug/`. Gradle 8.11.1, AGP 8.9.2, Kotlin 2.1.10, minSdk 26, targetSdk 35. Sony lists Android 12 or newer for DualSense support.

Tests use loopback UDP for the camera request and response, simulated Android views for the document picker, and synthetic image fragments. They also cover the packet format, malformed frames, independent controls, dead zones, proportional trigger mixing, bounded output, timeout and release behavior, camera fragment handling and Android UI behavior. The optional capture test reads the original PCAPdroid files from an absolute directory specified by the environment variable `LIFTPAD_CAPTURES`. The test skips if the variable is unset. Raw captures stay out of the project. To save Robolectric renders set `LIFTPAD_SCREENSHOTS` to an existing directory before running tests with `--rerun-tasks`.

## What the captures establish

Both recordings contain one seven-byte startup message from UDP 7070 and a stream of 14-byte controls from UDP 7060 to 192.168.28.1 port 7080. The first control packets followed the startup request by 3.710 and 2.449 seconds respectively. During Bench test, the app targets a 40 ms interval. It selects a Wi-Fi network with an IPv4 address on 192.168.28.0/24 and gateway 192.168.28.1, then binds each socket to that network and address. It does not request location or inspect SSIDs. Confirm the network by hand. The address checks alone cannot authenticate a device.

The four bytes at zero-based offsets 6 through 9 are called A, B, C and D. All four initially centered at 128 in the ordered recording. Assuming the requested sequence, A follows right stick horizontal, B left stick vertical, C right stick vertical and D left stick horizontal in the stock app. Liftpad maps these to strafe, height, forward and turn by default. Earlier assumptions about which vertical field means height conflict with this observation. The sender never sets the action byte at offset 10. The packet XOR at offset 11 covers offsets 6 through 10.

| Capture | Control frames | Checksum exceptions | Ordinary frames reproduced byte for byte |
| --- | ---: | ---: | ---: |
| First | 1,761 | 3 | 1,604 |
| Ordered | 2,658 | 0 | 2,408 |

An ordinary frame has a zero action byte and a matching checksum. The other valid frames have action flags. The tests check their integrity without replaying the actions. Both recordings lack inbound camera packets. The original receiver followed the four-byte header documented by [e88pilot](https://github.com/Volonid/e88pilot). That project describes a different control frame length.

### Camera image correction in 0.3.1

The ten second WiFiUFO sample contains 395 datagrams from port 7070. All carry type 0x04. The app sends zero flight controls during this check. The first release that showed this video could count an image as decoded even if it contained broad colored bands. Android can return a bitmap with incorrect pixels after a JPEG error.

For the recorded 640 × 480 JFIF layout, the receiver corrects one inverted byte per fragment before decoding. It uses the frame number, fragment number and actual packet length. The last fragment is usually shorter than the others. The receiver also checks for unexpected JPEG markers inside this single scan. This handling is limited to type 0x04 with a matching full first packet and JPEG layout. The separate 0x0C path keeps its original behavior. The original UDP payloads in a diagnostic ZIP stay unchanged. Rotation happens only in the display layer.

The receiver tracks up to four interleaved images, checks consecutive fragment numbers and rejects late or incomplete images. It limits decoding to 30 attempts per second. All three preview screens use the same assembler. An optional 640 × 480 fallback can retry a single header discrepancy after two matching successful decodes in the same session.

In the offline Android replay, 52 images started and 44 had a complete set of packets. All 44 decoded at 640 × 480. The replay test checks row differences on this specific flat scene to catch banding. Live pictures have no such scene restriction. A gap between incoming packets reached 1.78 seconds. Missing data can still cause pauses. These tests do not measure live latency or establish performance on the phone.

The private sample and signing key are excluded from this project. The optional replay test looks for the original `Liftpad-camera.zip` in `LIFTPAD_CAPTURES`. Other captures may have different content and packet counts. The game reference concerns the control layout only.

## Source map

All production Kotlin files are under `app/src/main/java/io/baxtor/liftpad/`.

* `AndroidPad.kt` reads Android axes with alternate mappings for right stick and analog triggers.
* `Controls.kt` contains the mixer, frame encoder and output gate.
* `BenchLink.kt` owns the two Wi-Fi sockets, timer, sender and receiver threads.
* `CameraActivity.kt` runs Live view, Camera check and Android document export.
* `LiveMonitor.kt` handles the saved 180° display rotation and clears stale images.
* `CameraProbe.kt` sends a single startup request and receives the sample.
* `FeedTrace.kt` bounds the sample, calculates stream statistics and writes the ZIP.
* `DroneWifi.kt` selects and binds the network interface for both tests.
* `Camera.kt` normalizes WiFiUFO VGA fragments and assembles JPEGs with gap and timeout checks.
* `MainActivity.kt` and `Panel.kt` implement the Android UI, device changes and lifecycle handling.

The app uses only the Android network state and internet permissions. No analytics, accounts, server, location permission, or device firmware changes are required.
