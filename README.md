# Liftpad Lab

Use a DualSense controller with a WiFiUFO camera drone from Android. Practice offline, switch between front and bottom cameras, and inspect exactly what the phone sends over Wi-Fi.

**[Download APK · 0.12.0](https://github.com/BAXTOR95/Liftpad/releases/download/v0.12.0/Liftpad-Lab-0.12.0.apk)** · [GitHub Release](https://github.com/BAXTOR95/Liftpad/releases/tag/v0.12.0) · [Verify download](docs/releases/0.12.0.md#verify-the-download) · [Controls](docs/flight.md) · [Contribute](CONTRIBUTING.md)

![Liftpad in landscape practice mode. A controller overlay shows movement and lift over an illustrated coastal road at sunset.](docs/flight-input.png)

*Flight mode in offline practice. The scales show your inputs. The scenery is an illustration.*

> [!WARNING]
> **Experimental hardware support.** Flight has not been verified. Landing requests have failed, and right stick movement after an emergency stop has restarted the motors. Keep the drone grounded. Disconnect the battery and remove all propellers before bench testing. Never hold a running drone.

## Try it without a drone

1. Install **Liftpad Lab 0.12.0** on Android 8.0 or later. If you installed a private debug build, see the [upgrade note](docs/releases/0.12.0.md#install).
2. [Pair your DualSense](https://www.playstation.com/en-us/support/hardware/pair-dualsense-controller-bluetooth/) in Android Bluetooth settings. Move a stick and let it center in Liftpad.
3. Open **Flight mode** and leave **Connect** alone. Choose **Game** or **RC** under **Controls**. Try the sticks and triggers, then hold Triangle to rehearse takeoff.

No controller handy? Drag the sticks and trigger bars on **Preview** to see how the app converts input into a packet. Preview sends nothing.

## Two layouts, one controller

| Requested motion | Game | RC |
| --- | --- | --- |
| Move forward, back or sideways | Left stick | Right stick |
| Turn | Right stick horizontally | Left stick horizontally |
| Climb or descend | R2 or L2 | Left stick vertically, with trigger override |
| Reduce sensitivity | Hold L1 | Hold L1 |

**Triangle** requests takeoff. **Cross** requests landing. **Circle** requests an emergency stop and can cut motor power. **R1** switches cameras. In Flight mode, **R3** selects direct right stick control, which can start motors. See the [full button map](docs/flight.md#dualsense-in-flight-mode) before using live controls.

## What works today

| Area | Current status |
| --- | --- |
| Controller | Tested with a DualSense Edge. Tune sensitivity and dead zone, then inspect each axis in Preview. |
| Video | Live video and lens switching worked on the reference dual camera drone. The landscape viewer has fit, fill, rotation and contrast controls. |
| Drone support | Built around a WiFiUFO drone that uses RCFPVPro and 14 byte control packets. Similar looking drones can use different protocols. |
| Flight | The app can send control requests. Motor state, height, battery level and touchdown remain unknown. A live picture cannot confirm that a command arrived. |

**Connect** in Flight mode starts the camera. **Enable controls** is a separate step. For camera checks, use [Live view](docs/bench.md#live-view). No account, cloud service or location permission is required.

## Help improve Liftpad

The most useful contributions right now are controller compatibility reports, synthetic camera tests and evidence about which vertical channel controls lift. You can work on all three without flying a drone.

[Build and test](CONTRIBUTING.md) · [Protocol notes](docs/protocol.md) · [Bench tools](docs/bench.md) · [Report an issue](https://github.com/BAXTOR95/Liftpad/issues/new/choose)

Liftpad is an independent project. Thanks to [e88pilot](https://github.com/Volonid/e88pilot) for documenting related drone protocols. The [protocol comparison](docs/protocol.md#action-field) explains why their command layouts differ.
