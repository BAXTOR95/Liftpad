# Contributing to Liftpad

You can build, test and improve Liftpad without a drone. Most tests use synthetic packets, Android views in Robolectric or UDP sockets on the local loopback interface.

## Where to start

| If you have | A useful contribution |
| --- | --- |
| An Android phone and gamepad | Try Preview with the drone off. Report the controller name, Android version, stick behavior and whether both triggers return to zero. |
| Kotlin experience | Add a regression test for interrupted controller input, a stale video frame or a missing JPEG fragment. |
| A compatible drone recording | Compare one labeled input with a centered sample using the [offline inspector](docs/bench.md#check-a-recording-without-connecting). Share a sanitized table of changes and explain what you actually observed. |
| Another drone model | Document its control packet length and camera format before proposing a profile. A similar network name alone cannot establish compatibility. |

For bugs, [open an issue](https://github.com/BAXTOR95/Liftpad/issues/new/choose) with the smallest example that reproduces the problem. For larger protocol changes, explain what evidence would distinguish the proposed mapping from the current one.

## Build and test

[![Android build and tests](https://github.com/BAXTOR95/Liftpad/actions/workflows/android.yml/badge.svg?branch=main)](https://github.com/BAXTOR95/Liftpad/actions/workflows/android.yml)

GitHub Actions builds the debug app, runs the public tests and checks release lint on pushes and pull requests to `main`. The workflow uses read-only repository access. It never signs or publishes releases.

Use JDK 17, Android SDK Platform 35 and Android SDK Build Tools 35.0.0. Open the repository root in Android Studio or set `ANDROID_HOME` to your SDK directory. The Gradle wrapper downloads dependencies on the first run.

From the project root on macOS or Linux, run

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

On Windows, run

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

Find the local APK in `app/build/outputs/apk/debug/` and test results in `app/build/reports/tests/testDebugUnitTest/index.html`. Android signs local debug builds with a development key. Use an emulator or a separate test device to keep an existing public installation intact.

To run just the flight state tests, use

```sh
./gradlew :app:testDebugUnitTest --tests '*FlightPilotTest'
```

## Source map

The app uses Android views and Kotlin. Start in [production code](app/src/main/java/io/baxtor/liftpad) or [tests](app/src/test/java/io/baxtor/liftpad).

| Area | Main files | Related tests |
| --- | --- | --- |
| Gamepad and tuning | `AndroidPad.kt`, `Controls.kt`, `MainActivity.kt`, `Panel.kt` | `ControlTest`, `PreviewTest` |
| Landscape UI | `FlightActivity.kt`, `FlightHud.kt`, `FlightButton.kt`, `PracticeScene.kt` | `FlightUiTest` |
| Flight commands | `FlightPilot.kt`, `FlightLink.kt`, `DroneWifi.kt` | `FlightPilotTest` |
| Video and camera checks | `Camera.kt`, `CameraProbe.kt`, `CameraActivity.kt`, `LiveMonitor.kt`, `FeedTrace.kt` | `VgaTransportTest`, `ProbeTest`, `CameraReplayTest` |
| Bench sessions | `BenchLink.kt`, `TriggerSession.kt`, `TriggerCycle.kt`, `TriggerActivity.kt` | `RepeatSessionTest`, `TriggerReplayTest`, `TriggerUiTest` |
| Offline inspection and logs | `ControlRecording.kt`, `PracticeExtras.kt`, `CommandTrace.kt`, `MotorLog.kt` | `PracticeExtrasTest`, `CommandTraceTest`, `MotorLogTest` |

## Optional local data

Leave these variables unset for a normal checkout. The capture tests expect specific historical recordings and skip when the corresponding variables are unset. The recordings are private. Use synthetic data for new regression tests.

| Variable | Purpose |
| --- | --- |
| `LIFTPAD_CAPTURES` | External directory containing the original `controls.pcap`, `ordered.pcap`, `actions.pcap` and `Liftpad-camera.zip` fixtures |
| `LIFTPAD_DUAL_CAMERA_CAPTURE` | Absolute path to the reference dual camera capture |
| `LIFTPAD_PREVIOUS_CSV` | Absolute path to the historical post-stop command trace |
| `LIFTPAD_SCREENSHOTS` | Existing output directory for simulated screens. Use `--rerun-tasks` to regenerate them. |

## Sending a change

1. Fork the repository and create a branch from `main`. Keep each pull request focused on one change.
2. For a protocol change, include synthetic inputs and expected bytes. Cover centering, stop priority and loss of input where relevant. Separate observed packets, the physical response and any interpretation.
3. Run the tests. Describe the result, including anything you could not verify. UI changes benefit from a screenshot of offline practice.
4. Open a pull request against `main`. Keep private captures, raw command logs, identifying network details, signing material and build outputs out of the pull request.

Flight has not been validated. No contribution requires a flight or powered motor test. Read the [bench guide](docs/bench.md) before handling hardware.
