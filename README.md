# Liftpad Lab 0.4.3

Liftpad Lab is a native Android app for testing the WiFiUFO camera connection and a DualSense control layout. The supplied APK updates **Liftpad Lab 0.4.2**, 0.4.1, 0.4.0, 0.3.1, 0.3.0 or 0.2.0. These releases use the same application ID (`io.baxtor.liftpad.lab`) and signing certificate. Android should offer an update. You can leave Lab installed. Liftpad 0.1.0 is a separate app with separate tuning settings. Copy any desired values from Tune before removing 0.1.0. The new APK keeps the Lab name so you can tell the installations apart.

This debug build supports offline practice and bench tests with all propellers removed. Keep the drone grounded. The pilot observed motor response with 0.4.2. Consistent startup, landing, emergency stop and behavior after signal loss remain unverified.

## What changed in 0.4.3

Open Triggers with the drone powered off to practice. Hold R2 fully for 0.6 seconds, release it, then take as long as you need before holding L2 fully for 0.6 seconds. Practice never opens a connection. The optional motor test has a separate six second landing timer, visible from the first takeoff request. A test permits a single cycle. No takeoff or landing button is needed.

During motor setup, the pilot checks the physical light. The old “LED marked steady” line recorded a stick movement. The app cannot see the LED. The new right stick check stays local. The report shows when the stick centered and whether L2, the timer or both requested landing. You can now move the controller without losing the report. Tap Practice offline to dismiss it.

### Interpreting the three 0.4.2 runs

| Run | What the phone recorded | What this establishes |
| --- | --- | --- |
| 1 | Timer at +6.00 s, stop at +7.80 s | No completed L2 hold before the timer. |
| 2 | 265 decoded frames, 701 neutral packets, no action packets | The camera supplied frames. The pilot described rapid flashing. There was no takeoff request to accept or reject. |
| 3 | L2 at +3.96 s, stop at +5.84 s | The pilot reported a steady light before moving the right stick and a successful motor test. The landing request preceded the separate stop by 1.88 s. |

The screen recording has no audio and does not show the motors. It cannot establish whether landing alone stopped them. Printed page 10 of the drone manual describes light patterns for the physical transmitter. It does not identify the cause of rapid blinking during these Wi-Fi retries. A successful run after cycling power does not establish that cycling power fixed the issue.

The optional motor test still sends a single camera request, waits at least 7.06 seconds for video, then sends centered controls for at least five seconds and 125 packets. It continues sending neutral while you look at the light and confirm with the right stick. A camera stall before takeoff clears the stick check. The setup deadline of about 37 seconds includes the camera wait. It cannot trigger takeoff. Only a new R2 hold after confirmation can do that.

The final screen shows completed local UDP sends and decoded frames. The test keeps no video or packet log on disk. It does not measure delivery or motor response.

![Simulated motor report with example counts](docs/motor-report.png)

| Reading | Interpretation |
| --- | --- |
| Landing request | L2 hold, 6 s timer, or both if both conditions became true on the same control tick. None sent means the app logged no successful landing send. |
| From takeoff | Time of the first successful local land and stop sends relative to the first successful local takeoff send. Motor behavior is unknown. |
| Stick centered | Time from the first centered control until the local right stick check finished. There is no LED telemetry. |
| UDP | Local camera and control ports, followed by the destination port. Expected values are 7070, 7060 and 7080. |
| Camera only, Centered | Time between the local startup send and first control, then between the first control and first recognized takeoff request. |
| Takeoff, Land, Stop | Number of matching packets. A typical uninterrupted cycle has about 25, 25 and 24. These are repeated packets for one cycle. |
| Longest gap | Maximum time between completed control sends, including stop packets. The target spacing is 40 ms. |
| Mismatches | Unexpected local ports, invalid frames or an unrecognized payload. This count excludes timing and ignores the drone’s response. |

Keep the controller and phone stationary after the cycle until you have checked the motors and safely disconnected power. If RCFPVPro and Liftpad both fail under the same conditions, pause the software tests. If only Liftpad fails, keep the test summary for comparison. The phone does not measure the drone battery level.

## Triggers

Use **Triggers** at the top of the controller card. This opens untimed offline practice. With the drone off, pair your DualSense and move a stick, then let it center. Practice works with an analog controller. A controller that only reports digital trigger buttons is unsupported here. R1 is unnecessary.

| Input | Result in practice and in the optional motor test |
| --- | --- |
| Center the sticks and hold R2 fully for 0.6 s | One takeoff request. Releasing before the hold completes cancels the request. |
| Release R2 after the request | Return to centered controls. The first pull cannot also request a climb. |
| Squeeze either trigger gently | R2 requests a climb, L2 requests a descent. The test uses the selected height channel only. |
| Hold L2 fully for 0.6 s with R2 released | Request a normal landing. The test ends with a separate motor stop request. |
| Circle or the red stop control during a motor test | End the test early. If a takeoff transmission was attempted, send emergency stop requests. |

These labels describe commands. There is no confirmation of motor state, altitude, hovering or touchdown. The supplied manual (printed page 11) describes automatic ascent to 1.5 meters for the physical controller. That behavior may differ over Wi-Fi. The camera cannot establish ground contact. Treat every real takeoff request as capable of starting the motors and launching the drone.

![Offline trigger practice](docs/triggers.png)

### Optional motor test with all propellers removed

**This mode can start the motors. Never use it in flight.** First try Practice with the drone off. Read the [motor test safety guidance](https://docs.qgroundcontrol.com/master/en/qgc-user-guide/setup_view/motors.html).

1. Disconnect the battery before removing all four propellers. Put the drone on a stable, level bench. Keep the original remote off and keep people, pets and loose objects clear. Make sure you can disconnect the battery safely without reaching over the motors. If you cannot, stay in Practice.
2. Close RCFPVPro and PCAPdroid. Power on the drone and join its Wi-Fi. Open **Triggers**. Move a stick and release it. **Motor test** becomes available in the ready state. This separate test has two confirmations. Enabling the test starts the link. It does not request takeoff.
3. Leave all controls released while the camera starts and the app sends neutral. At **Wait for a steady light**, check the light on the drone. If it keeps flashing, cancel with Circle. Once the light stays solid, move the right stick halfway and release it. Keep both triggers released. This step checks the controller locally. Moving the stick cannot pair the drone.
4. If the light stays solid at **Ready for R2**, hold R2 fully for 0.6 seconds. Release R2 at the prompt. At **Hold L2 to land**, hold L2 fully for 0.6 seconds, then release when the landing request appears. The six second timer starts with the first takeoff request. If behavior is unexpected, use Circle or the red stop control. Keep clear and disconnect power as soon as it is safe.
5. The summary stays visible until you leave it. There is no automatic rearming. If you plan a separate test, power down between sessions and rejoin the drone Wi-Fi after startup. That gives each test a similar starting point. A new live run requires both confirmations again.

![Simulated light prompt](docs/light-prompt.png)
![Simulated landing prompt](docs/landing-prompt.png)

Both gestures use an 85% threshold. Small vertical requests are capped at 12 steps either side of center, time out after 400 ms without fresh motion input and cannot adjust sideways motion or yaw. The initial R2 hold cannot also request climb. During the test, lift follows the height channel selected in Tune. Channel B versus C remains unverified. The action packets themselves keep all four channels centered.

The app requests landing automatically six seconds after the first takeoff request if L2 has not already done so. It sends landing for about one second, centers for 0.8 seconds, then attempts 24 stop packets at 40 ms intervals. It may stop sooner on controller removal, stale video, Wi-Fi change, activity focus loss, app stalls or transmission errors. Continued delivery cannot be guaranteed after any interruption. The stop can cut power while airborne. This is a bounded bench test. It cannot be used for a normal flight.

### Evidence for the command mapping

The labeled PCAPdroid recording contains 1,370 14-byte control frames over 55.30 seconds. The first control frame is about 12.01 seconds into the file. All pass the existing packet check. The last launch burst starts at 48.28 seconds and the only emergency stop burst starts at 50.66 seconds, both relative to the first control frame. The capture contains outbound commands without drone feedback.

| Action field | Observed frames | How the trigger test uses it |
| --- | ---: | --- |
| 00 | 828 | Ordinary input or centered controls |
| 01 | 267 | Takeoff request |
| 02 | 241 | Landing request |
| 03 | 10 | Overlapping requests, excluded |
| 04 | 24 | Emergency stop request |

The counts represent repeated packets. They cannot identify individual taps. All 532 single-action frames match the trigger encoder byte for byte. Separate [RCFPVPro protocol notes from Lucien Loiseau](https://marlinski.org/2026/12/13/bumblebee-toy-drones-3d-mapping.html) describe the same action fields on another 14-byte model. They give a different vertical-channel assignment. This build preserves the prior Tune choice. Physical behavior still needs verification.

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

`TriggerReplayTest.kt` uses synthetic inputs and timing variation to reproduce the reported control counts, timer, setup timeout and L2 landing times. The inputs are examples consistent with the screenshots. They do not simulate the motors or the LED.

Tests use loopback UDP for the camera request and response and the motor sequence (127.0.0.1 on ports 7060, 7070 and 7080), simulated Android views for the document picker, and synthetic image fragments. They also cover the packet format, malformed frames, independent controls, dead zones, proportional trigger mixing, bounded output, timeout and release behavior, camera fragment handling and Android UI behavior. The optional capture tests read the original PCAPdroid files from an absolute directory specified by the environment variable `LIFTPAD_CAPTURES`. These tests skip if the variable is unset. The labeled test uses PCAPdroid_22_Dec_20_07_51.pcap. Raw captures stay out of the project. To save Robolectric renders set `LIFTPAD_SCREENSHOTS` to an existing directory before running tests with `--rerun-tasks`.

## What the captures establish

The first two recordings each contain one seven-byte startup message from UDP 7070 and a stream of 14-byte controls from UDP 7060 to 192.168.28.1 port 7080. The first control packets followed the startup request by 3.710 and 2.449 seconds respectively. During Bench test, the app targets a 40 ms interval. It selects a Wi-Fi network with an IPv4 address on 192.168.28.0/24 and gateway 192.168.28.1, then binds each socket to that network and address. It does not request location or inspect SSIDs. Confirm the network by hand. The address checks alone cannot authenticate a device.

The four bytes at zero-based offsets 6 through 9 are called A, B, C and D. All four initially centered at 128 in the ordered recording. Assuming the requested sequence, A follows right stick horizontal, B left stick vertical, C right stick vertical and D left stick horizontal in the stock app. Liftpad maps these to strafe, height, forward and turn by default. Earlier assumptions about which vertical field means height conflict with this observation. The original Bench test always keeps the action byte at offset 10 clear. The separately confirmed motor test uses the actions documented above. The packet XOR at offset 11 covers offsets 6 through 10.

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

* `TriggerActivity.kt` separates offline practice and the real motor test.
* `TriggerCycle.kt` implements the input gestures, time limits and mutually exclusive command encoding.
* `StickCheck.kt` recognizes a new right stick movement and release with the other controls centered.
* `TriggerSession.kt` handles the startup delays, live one-cycle test, preconditions and stop sequence.
* `MotorLog.kt` checks successful local sends against the captured action bytes and summarizes timing and port information.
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
