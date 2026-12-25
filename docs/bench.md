[Liftpad](../README.md) / [Flight mode](flight.md) / [Bench tools](bench.md) / [Protocol](protocol.md) / [Contributing](../CONTRIBUTING.md)

# Bench tools

These tools are separate from [Flight mode](flight.md). The controls and timers below apply only to the named screen.

| Open | Purpose | Output |
| --- | --- | --- |
| [Preview](#controller-preview-with-the-drone-off) | Check axes, trigger range and dead zone | Local only |
| [Camera check](#live-view) | View the feed or export a short sample | Camera requests only |
| [Bench test](#optional-wi-fi-bench-test) | Inspect network and control timing | Centered controls by default, optional limited output |
| [Triggers](#manual-motor-test) | Rehearse the buttons or inspect a recording | Local until you enable the motor test |
| [Motor test](#optional-motor-test-with-all-propellers-removed) | Compare local sends with observed motor behavior | Real commands |

> [!WARNING]
> Disconnect the battery, then remove all propellers before any bench test. Keep clear of the motors. Never use these tools in flight.

## Controller preview with the drone off

1. Install the [public APK](../README.md) or [build a local copy](../CONTRIBUTING.md).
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

## Live view

1. With the battery disconnected, remove all four propellers. Keep the original remote off. Put the drone on a level surface and keep clear of its motors.
2. Close the other drone apps and PCAPdroid. Power the drone on. Join its Wi-Fi network and keep the connection when Android reports no internet.
3. Open **Camera check**. Tap **Live view**. A controller is optional. The app sends one camera startup request. It sends a camera switch request only when you press the button or R1 during a fresh live feed. It sends no flight commands and collects no exportable sample in this mode.
4. With a fresh image, press **R1 · Switch** once and check the scene. The app shows a request count. Liftpad discards incomplete frames and resets its decoder after sending it. A new request needs a fresh image and a 1.5 second pause. There is no reliable lens ID. The separate Bench test still uses R1 for limited output when explicitly enabled.
5. The image starts turned 180° for this camera. Tap **Rotate 180°** to change it. Liftpad remembers this setting for Live view, Camera check and the bench preview. Rotate your phone for a larger view. The badge indicates whether the image is current. If 600 ms pass without a fresh decoded image, the picture clears. Incoming video can be intermittent. Never use this feed for flight.
6. Tap **Stop view** and disconnect the drone battery. The viewer also stops when the app loses focus, the Wi-Fi network changes, or ten seconds elapse without a packet from the drone.

## Optional 10 second diagnostic check

Use **Camera check** on the main screen for this test. No controller or packet capture app is needed.

1. With the battery disconnected, remove all four propellers. Keep the original remote off. Place the drone on a level surface facing a blank wall. Keep clear of the motors.
2. Close RCFPVPro, any active PCAPdroid capture, and any other drone app. Power on the drone. Join its Wi-Fi and stay connected when Android reports no internet.
3. In Liftpad Lab, tap **Camera check**, then tap **Start check**. Keep the screen in the foreground for up to ten seconds. The app sends one startup request. This screen never opens the control socket or sends stick, motor or takeoff commands.
4. Once the check ends, disconnect the drone battery. With at least one incoming packet, tap **Save ZIP** and choose a local folder in the Android file picker. The default filename is `Liftpad-camera.zip`. A sample is useful even when Frames reads zero. If Packets stays at zero, take a screenshot of the message. No file is needed in that case.
5. Treat the ZIP as camera footage. Avoid filming anyone or anything private. The screen holds one sample in RAM until you clear it or leave. Save it before closing the screen. Android may reclaim the app in the background. Liftpad does not automatically share the file. Clearing the sample leaves the exported ZIP in the folder you chose.

<img src="camera.png" width="260" alt="Camera check before recording">

### Reading the results

Packets counts UDP datagrams from the expected drone address on the camera socket. Avg KiB/s uses payload bytes divided by elapsed time. The graph shows relative bytes in 250 ms intervals. Frames counts actual successful image decodes. Format hints use byte patterns and can be wrong. The preview tries complete JPEG payloads and ordered four-byte header fragments, including alternative type bytes and sequence numbers starting at zero or one. A camera response does not establish that the drone understands flight commands.

The camera check stops on request, loss of focus, network change, a socket error, or the first of ten seconds, 4,096 datagrams and 6 MiB of payload. Packets are saved whole. The ZIP contains `summary.json`, `packets.csv`, `payloads.bin` and `README.txt`. The CSV records relative microseconds, source port, payload offset, byte length and possible JPEG marker locations. Only incoming payload bytes go into the binary file. It is not a system traffic capture. A cloud folder in Android's file picker can sync any file you choose to save there.

## Optional Wi-Fi bench test

**Never fit the propellers during this test.** With the battery disconnected, remove all four propellers and keep track of their original locations. Keep fingers clear of the motor shafts. See the [motor test safety guidance](https://docs.qgroundcontrol.com/master/en/qgc-user-guide/setup_view/motors.html).

1. Close RCFPVPro fully so the two local UDP ports are free. Turn the original remote off. Power the drone on a level bench, connect the phone to the drone Wi-Fi and keep the connection even though Android reports no internet. Do not run a VPN packet capture during this test.
2. Select **Bench test** and read the prompts. Leave **Allow limited stick output with R1** off. Start the test. After the single startup packet, all controls stay centered. Even centered packets can affect the drone's state.
3. Watch the status. “Sent” counts local control sends. “RX” counts datagrams from the drone address on the camera socket. “Frames” counts decoded JPEGs. A rising sent count alone cannot establish delivery. Zero RX does not prove that controls failed. If a picture appears, stale frames disappear after 600 ms. Bench mode does not record packets. Use Camera check for an export.
4. Tap **Stop test**. Circle also ends the session on a recognized controller. The app attempts three final neutral packets and closes both sockets. Neither action guarantees that the motors stop. Disconnect the battery. Record the final counts and any LED changes.
5. An optional separate test allows small physical controller inputs. Only enable it after checking neutral with all propellers still removed. Center both sticks, release the triggers, press R1 and wait for “Limited output.” Immediately move one axis gently, then let go of R1. The sender permits at most 12 counts either side of 128 for up to two seconds per press. It centers earlier if Android stops reporting changes for 400 ms, which can happen while holding a steady input. Release R1 and re-center before another test. Touch preview cannot drive the drone.

The separate **Bench test** ends after 30 seconds, on detected controller removal, Wi-Fi change, focus loss, timing trouble or a send error. A socket cannot ensure the drone receives a neutral command after radio loss. Centering cannot ensure braking, position hold, or a specific motor response. There is no automatic reconnect. Leave the drone grounded until the meanings of the vertical fields, action flags and loss-of-signal behavior are independently established.

## Triggers

For offline practice, open **Triggers** from the controller card. The following recovery behavior is specific to this tool. In Flight mode, **Live stick** can send movement.

* Live recovery now sends only centered control packets after the emergency burst. A separate sender check rejects off-center commands outside an active run. Circle remains available for another emergency stop.
* The right stick diagram is for offline practice. The stick check before Triangle stays local. The motor test requires a fresh Triangle hold to send another takeoff command.
* [Reconnect once](#reconnect-once) still sends the startup request. Its effectiveness by itself is unknown. The optional e88pilot timing is off by default. A power cycle may be necessary.
* The results show up to twelve completed runs and count any off-center control frames after emergency stops. [Save command log](#reading-the-report) exports local sends.
* [Cross](#landing-behavior) is unchanged. Land remains unreliable. Use Circle immediately if a motor keeps turning.

## Manual motor test

**Manual is the default.** Leave **Optional timed test** off. With a healthy connection and the app in the foreground, elapsed time alone never requests landing or an emergency stop during a run. Stay with the drone and keep Circle within reach. The app cannot tell whether the motors are spinning.

The count starts at the first takeoff request and restarts with each accepted Cross request. The motor check stays open until you confirm that all four motors are stationary, request an emergency stop or the app detects an interruption. The setup and idle limits apply before launch and after confirmation.

For a time limit, select **Optional timed test** when enabling the test. That session requests landing on Cross or at six seconds from takeoff, whichever comes first. The timer sends one landing burst. An unconfirmed timed run requests an emergency stop about five seconds after the first landing request. Each new session defaults to manual. Check the button label before you begin.

<img src="triggers-confirm.png" width="260" alt="Manual test selected in the confirmation dialog">

### Controls

Use **Triggers** on the controller card. Start in offline practice with drone power disconnected. Move a stick and let it center. Check all three face buttons in practice before considering the motor test. Hold and release Triangle, tap Cross and wait for **Practice motor check**. Tap Cross again and look for **Landing request 2**. Circle resets practice. This sequence sends no Wi-Fi traffic.

| DualSense input | Action |
| --- | --- |
| Triangle | With the sticks centered and triggers released, hold for 0.6 seconds at the ready prompt to request takeoff. Release Triangle. An early release cancels the hold. |
| R2 | Proportional up input during the active phase. Full pressure has no special action. |
| L2 | Proportional down input during the active phase. Full pressure has no special action. |
| Cross (X) | Tap to request a normal landing, even during takeoff. Hold with other controls centered until **Release Cross** for a second burst. A fresh press at the motor check starts another request. |
| Circle | Requests an emergency stop after takeoff. A healthy manual session stays open for a motor check. Cancels initial setup or resets offline practice. |

**Triangle can start the motors and request automatic ascent.** The known command is takeoff. We have no verified command to arm at idle. The app cannot confirm motor status, altitude, vertical direction or ground contact. The supplied manual (printed page 11) describes an automatic ascent to 1.5 meters for the physical remote. Behavior over Wi-Fi may differ.

The button positions follow the [Android DualSense Edge layout](https://android.googlesource.com/platform/frameworks/base/+/7aa77009014f/data/keyboards/Vendor_054c_Product_0df2.kl). Triangle, Cross and Circle map to Android Y, A and B respectively. Only the selected controller can request takeoff or normal landing. Circle remains available from any gamepad.

<img src="triggers.png" width="260" alt="Offline practice">
<img src="practice-stick.png" width="260" alt="Offline right stick preview">
<img src="practice-retry.png" width="260" alt="Offline landing retry">

### Extra controls in offline practice

In **Triggers**, try the buttons under **Extra controls** with the drone powered off. You can also tap the tiles. These previews explain the functions described for the physical remote on pages 10 and 12 of the supplied manual. They never send packets. Starting a motor test clears the previews and disables these shortcuts. Circle resets practice.

| Input | What to look for |
| --- | --- |
| Square | Preview level calibration. The drone uses a flat, stationary position as its level reference. |
| L1 | Toggle the headless example and move the left stick. Arrows show how travel changes for a drone facing right. With headless on, forward follows the original heading. Toggle it off to use the nose as forward. |
| R3, then left stick | Click the right stick, then move the left stick halfway to choose a direction for a simulated 360° flip. Click R3 again to cancel before choosing. |

<img src="headless.png" width="260" alt="Offline shortcuts and headless mode example">

The extra buttons above are simulations. Read the [action table](protocol.md#action-field) before interpreting a capture.

### Check a recording without connecting

In offline practice tap **Inspect RCFPVPro recording…** and choose a local PCAPdroid file. Liftpad reads classic little endian PCAP with raw IP records and microsecond timestamps, up to 16 MiB and 100,000 records. It checks outgoing IPv4 UDP controls and two camera messages for the configured drone endpoint. It ignores other traffic. It displays counts, first appearances relative to the first valid control and the ranges of channels A through D. A skipped frame is a matching control datagram with an incompatible length or a failed frame check.

Compare a recording of one known app action with an idle recording. An unmapped byte is a clue. Its meaning still requires a labeled action and an independent observation of the drone. The inspector never saves, uploads, replays or binds a recorded command. It cannot establish which physical axis moved.

For the **Axis check**, the reference input is a recording of only the RCFPVPro left vertical control. Its order must be centered, up, centered, down, centered. Allow about one second at each position. Do not include takeoff, landing, emergency or other commands. Use the same propeller precautions as for motor tests. The inspector requires at least four samples per position, ignores ten counts of jitter either side of center, and declines to suggest a preset on mixed axes, bad frames, large gaps or unexpected polarity. The current trigger setting is shown separately. A result identifies the changing byte given that input order. It cannot establish altitude or the drone’s physical response. Only **Tune** changes the setting.

### Landing behavior

Release the triggers and center both sticks. A tap of **Cross** sends one group of up to 25 centered Land packets over one second. To request two groups, keep holding Cross until **Release Cross** appears at about 1.1 seconds. Liftpad inserts one neutral packet, starts the second group and then returns to neutral. Continued holding cannot add more groups. Cross can interrupt takeoff and vertical input. An off-center control cancels the extra group.

If any motor keeps turning or you are unsure, press **Circle** immediately. Do not wait for a retry or timer. A retry requires a fresh Cross press after the motor check appears. Presses during the original request never queue another one. Each retry invalidates the previous check, keeps lift centered and leaves the optional timed emergency deadline unchanged.

Both single and paired requests have sometimes failed. Identical sequences around a landing request can have different reported outcomes. A successful local send cannot establish delivery or motor response.

<img src="hold-land.png" width="260" alt="Holding Cross for a second burst">
<img src="release-land.png" width="260" alt="Releasing Cross when the second burst starts">

## Optional motor test with all propellers removed

**This mode can start the motors. Never use it in flight.** First try Practice with the drone off. Read the [motor test safety guidance](https://docs.qgroundcontrol.com/master/en/qgc-user-guide/setup_view/motors.html).

1. Disconnect the battery before removing all four propellers. Put the drone on a stable, level bench. Keep the original remote off and keep people, pets and loose objects clear. Make sure you can disconnect the battery safely without reaching over the motors. If you cannot, stay in Practice.
2. Close RCFPVPro and PCAPdroid. Power on the drone and join its Wi-Fi. Open **Triggers**. Move a stick and release it. **Motor test** becomes available in the ready state. The timed test and reconnect switches are optional. Enabling the test starts the link. It does not request takeoff.
3. Follow the [motor test sequence](#repeating-a-motor-test) below. If the light blinks rapidly or you are unsure, cancel setup with Circle or end the session between confirmed runs.
4. When finished, keep clear and disconnect power when safe. Save the command log or screenshot the summary before tapping **Practice offline**. Practice sends no Wi-Fi traffic.

<img src="light-prompt.png" width="260" alt="Simulated light prompt">
<img src="landing-prompt.png" width="260" alt="Simulated landing prompt">

At the default 30% lift setting the trigger range spans 12 bench steps in each direction. Tune changes sensitivity. Simultaneous squeezes above the release threshold center the output. The motor test also centers the output after 400 ms without a fresh axis event, which can happen during a steady hold. Offline practice can display a held squeeze indefinitely. Key events never extend the freshness of the analog input. During a run the sticks never generate lateral or yaw commands. The action packets themselves keep all four channels centered.

An interruption after takeoff ends the session. The sender attempts an emergency stop on detected controller removal, stale video, Wi-Fi change, loss of app focus, scheduling gaps or transmission errors. No packet delivery is guaranteed. An emergency stop can cut motor power in the air.

## Repeating a motor test

Liftpad keeps the camera and control sockets open between runs when the pilot has confirmed that the motors stopped. The app never requests another takeoff on its own.

One pilot reported that the motors started while the light blinked slowly. A solid light or a slow blink alone cannot confirm readiness. The app cannot read the LED. Cancel setup for rapid blinking or if anything is unclear.

| Stage | What Liftpad does | What you do |
| --- | --- | --- |
| Video | Waits up to 10 seconds for two decoded frames with the latest less than 600 ms old | Leave the controls released. Video alone cannot establish motor readiness. |
| Setup | Sends neutral controls at a target interval of 40 ms for at least one second and 25 packets | Watch the physical light. Wait for the prompt. |
| Stick check | Keeps sending neutral. A camera interruption resets the first check. | At the prompt, move the right stick halfway and release. This movement stays local. |
| Ready for Triangle | Requires a fresh hold after the stick check. Sends up to 25 takeoff packets within one second. | Hold Triangle for 0.6 seconds and release to request takeoff. |
| Vertical input | Displays or sends limited vertical input after takeoff and release. | Squeeze R2 to go up or L2 to go down. Release both to center. |
| Landing | In manual mode, waits for Cross and then displays elapsed time since the request. | Press Cross to request landing. Circle requests an emergency stop. |
| Check all four motors | Sends neutral while awaiting your observation. Manual mode has no confirmation deadline. | If any motor is turning or you are unsure, press Circle immediately. Only if all four are stationary, release the controls and report whether you saw them spin. **All stayed off** ends the session. |
| Between runs | Keeps the connection open and sends neutral for up to 30 seconds before idle timeout | Tap **End session** to finish. To repeat, move the right stick halfway, center it and wait for the next Triangle prompt. |

### Finish normally or stop the motors

To finish after a confirmed landing, tap the green **End session** button in **Between runs**. This closes the link without sending emergency commands. Android Back at that prompt has the same effect. The red **Emergency stop** button stays at the bottom of the screen.

After a takeoff request, press **Circle** or tap the red button for an emergency. Liftpad attempts 24 stop packets. No command guarantees a physical stop. In a healthy manual test, Liftpad keeps the same camera and control sockets open. It then sends only neutral controls while waiting for a new check. This also applies to an emergency stop between runs.

1. Release the controls. Stay clear. If a motor keeps spinning or you are unsure, press Circle again and disconnect power when safe. Do not confirm.
2. Check all four motors. If none ever moved, **All stayed off** records a failed start and ends the session. If they spun and all four are visibly still, choose **Motors spun, now all four stopped**. Between runs use **All four motors stopped**.
3. Leave the sticks and triggers centered. If the LED still blinks rapidly, end the session or use **Reconnect once**. If any motor turns, press Circle immediately. End the test if unsure.
4. If all four motors remain still and rapid blinking has stopped, **No rapid blinking** returns to the local stick check. Another takeoff requires a new stick movement, release and fresh Triangle hold. Camera frames and the light alone cannot establish readiness.

Stick movement during the link check stays local. Recovery by right stick has triggered unexpected motor starts even without a takeoff command.

#### Reconnect once

In the default manual test, **Reconnect once** becomes available after you confirm the motors are still and at least 1.7 seconds have passed since the last emergency stop send. Leave the controls centered. This sends three copies of the startup request on the existing camera socket. After **Reconnect sent**, Liftpad sends centered controls for at least one second and 25 packets before the light check. A successful send cannot verify that the drone accepted the request.

For a separate experiment, select **Optional e88pilot reconnect** before enabling a manual test. This adapts [e88pilot’s delayed handshake](https://github.com/Volonid/e88pilot/blob/ef6193643df43f785b6c6f99f30c675c9a03d813/backend/protocols/e88pro_rc_protocol_adapter.py#L77-L94). Liftpad keeps its captured 14-byte commands and 24 stop packets. It attempts the handshake once on the first control tick at least 1.7 seconds after the final stop send, even if the motor check is still open. Keep the controls centered. An input conflict at the deadline skips the automatic attempt. A new emergency supersedes a pending attempt. There are no periodic retries. A handshake never sends movement or takeoff. It cannot verify that the motors are stationary.

A timed test ends on emergency stop. A detected interruption after takeoff in either mode still triggers the emergency sequence and closes the session. Keeping sockets open cannot guarantee that the drone will accept another command.

<img src="stop-check.png" width="260" alt="Simulated manual stop check">
<img src="link-check.png" width="260" alt="Simulated light check after emergency stop">
<img src="recheck-link.png" width="260" alt="Simulated check after reconnect">

<img src="motor-check.png" width="260" alt="Simulated motor check">
<img src="between-runs.png" width="260" alt="Simulated standby prompt">

### When setup cannot find the drone

If **No drone Wi-Fi route** appears, Liftpad found no matching direct Wi-Fi network, local address or gateway. The report identifies the missing step. No startup packet went out. Tap **Open Wi-Fi settings** to check the connection. The app never switches networks or restarts a test on its own.

<img src="missing-wifi.png" width="260" alt="Simulated setup with no direct Wi-Fi network">

### Reading the report

The app counts decoded camera frames and successful local sends. After the test, **Save command log** opens the Android document picker. The CSV includes up to the latest 16,384 local sends, their sequence numbers, relative times in milliseconds, source ports, action bytes, A through D and payload hex. The log stays in memory until you save or leave the results. It excludes camera images, IP addresses and device identifiers. A normal session with every stop confirmed by the pilot can show **Stop 0**. This means no emergency command was sent.

| Reading | Interpretation |
| --- | --- |
| Spins seen by pilot | Attempts marked as having spun and then stopped, divided by takeoff requests. An unconfirmed attempt or a report that the motors stayed off never adds to the numerator. |
| Stopped after Land, After emergency | Counts the last action before the pilot reported a spin and stop. The app cannot measure which command caused it. |
| Reconnect requests, Packets sent | Attempts and locally sent handshake copies on the camera socket, separate from control totals. |
| Controls after stop, Off center | Totals across all intervals after emergency stop and before a new takeoff. The first count covers ordinary action 00 packets. The second counts any whose axes differ from 128 and should remain zero. |
| Last stop to reconnect | Elapsed time from the last stop packet to the latest reconnect request. |
| No rapid blink reported after reconnect | Number of times the pilot selected the no rapid blinking option after a reconnect. |
| Last lift to Land | Elapsed time between the last nonzero lift packet and the first landing packet, if lift was used. |
| Since last stop | Time and decoded camera frames from the last emergency packet to the next takeoff request, or to the last control send for a final stop. These counts do not confirm motor control. |
| Run | One takeoff attempt. Cross or a pilot emergency stop in manual mode. In timed mode, Cross, the 6 s timer or both on the same control tick. The times with a plus sign are relative to that run's first takeoff send. |
| Land to check | Time from the first land send to the pilot's confirmation. This includes reaction time. |
| Takeoff, Land, Lift within a run | Local packet counts. Land 25 + 25 means two groups with 25 sends each. Lift counts ordinary packets with a nonzero vertical input, including partial trigger movements. |
| Landing requests, Last retry | Each accepted press or timed landing counts once. Last retry shows the latest retry time relative to takeoff. |
| Land bursts, Land to stop | Number of packet groups in the unconfirmed run and time between the first landing and first emergency stop sends. A held Cross request can make two groups. |
| Pilot stops, Between runs, Stop checks | Manual emergency requests that began sending, how many occurred after a confirmed run, and how many stop checks you confirmed. A repeated stop requires a fresh check. |
| Startup to stick | Time from the camera request until the first stick check finishes. This includes the pilot's reaction time. |
| Stick centered | Time from the first centered control until the first local right stick check finished. The app cannot see the LED. |
| UDP | Local camera and control ports, followed by the destination port. See the [protocol notes](protocol.md) for the ports. |
| Camera only, Centered | Time between the local startup send and first control, then between the first control and first takeoff request. Includes time spent waiting for the pilot. |
| Takeoff, Land, Stop | Cumulative packet counts across all runs. Each action repeats over multiple packets. |
| Longest gap | Maximum time between completed control sends, including stop packets. The target spacing is 40 ms. |
| Mismatches | Unexpected local ports, invalid frames or an unrecognized payload. This count excludes timing and ignores the drone’s response. |

<img src="motor-report.png" width="260" alt="Simulated motor report with example counts">
