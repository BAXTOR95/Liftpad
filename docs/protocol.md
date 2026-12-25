[Liftpad](../README.md) / [Flight mode](flight.md) / [Bench tools](bench.md) / [Protocol](protocol.md) / [Contributing](../CONTRIBUTING.md)

# WiFiUFO protocol notes

Liftpad targets the 14 byte control frame observed with RCFPVPro and a dual camera WiFiUFO drone. The same product name or SSID can appear on different hardware. These notes describe the packets the app sends and receives. A local send gives no proof of a motor response.

## Transport

`DroneWifi` looks for a direct Wi-Fi connection on `192.168.28.0/24` with gateway `192.168.28.1`. The app binds both UDP sockets to that network. The address check cannot authenticate a device.

| Local UDP port | Peer | Purpose |
| --- | --- | --- |
| 7070 | `192.168.28.1:7080` | Camera startup, switch requests and incoming video |
| 7060 | `192.168.28.1:7080` | Control packets every 40 ms while enabled |

`Wire.hello()` sends `CC 5A 01 82 02 36 B7`. The separate lens request is `CC 5A 01 82 02 38 B9`. Switching cameras worked on the reference hardware. The stream has no verified lens ID.

## Control frame

A centered packet without an action is `CC 5A 01 83 09 66 80 80 80 80 00 00 99 74`. Offsets start at zero. Values below are hexadecimal.

| Offset | Example | Meaning |
| --- | --- | --- |
| 0 to 5 | `CC 5A 01 83 09 66` | Fixed header |
| 6 to 9 | `80 80 80 80` | Channels A, B, C and D, centered at 128 decimal |
| 10 | `00` | Action |
| 11 | `00` | XOR of bytes 6 through 10 |
| 12 to 13 | `99 74` | Trailer |

In an ordered recording, A followed the right stick horizontally, B the left stick vertically, C the right stick vertically and D the left stick horizontally. This interpretation assumes the reported order. Physical directions still need independent verification. Liftpad defaults to lift on B and forward on C. Tune and the Flight controls can exchange the two vertical fields.

## Action field

Outgoing RCFPVPro packets provide reference values for tests. The app cannot read a motor acknowledgement.

| Action field | How the trigger test uses it |
| --- | --- |
| 00 | Ordinary input or centered controls |
| 01 | Takeoff request |
| 02 | Landing request |
| 03 | Overlapping requests, excluded |
| 04 | Emergency stop request |

[RCFPVPro protocol notes from Lucien Loiseau](https://marlinski.org/2026/12/13/bumblebee-toy-drones-3d-mapping.html) describe the same action fields on another 14-byte model. They give a different vertical-channel assignment. This build preserves the prior Tune choice. Physical behavior still needs verification.

The [e88pilot Android encoder](https://github.com/Volonid/e88pilot/blob/ef6193643df43f785b6c6f99f30c675c9a03d813/e88pilot-android/app/src/main/java/com/e88pilot/app/control/E88Protocol.kt#L27-L58) uses 26 bytes and a second action field. Its calibration bit has the same value as emergency stop on this 14 byte model. The [older e88pilot flag table](https://github.com/Volonid/e88pilot/blob/dea7502fba49a659b8b6ba918e55d6306be16980/backend/protocols/cooingdv_rc_protocol_adapter.py#L54-L67) suggests three more labels. The inspector marks each as tentative. Triggers never sends these flags. The separate Signal lab can send centered 10 and 80 frames.

| Flag | Possible meaning |
| --- | --- |
| 08 | Roll or flip |
| 10 | Headless mode, called Vientiane in the app |
| 80 | Level calibration, called Correct |

A recording shows the outbound messages. It cannot identify which buttons were touched, prove their effects or establish that the drone received them.

## Interpreting recovery

In Flight mode, Live stick drives A and C directly while B and D remain centered. An action of `00` can still move motors. One observed recovery after an emergency stop included a brief motor start. The separate Triggers tool keeps its post-stop stick checks local. A new camera frame, a light change and a matching checksum each answer different questions. None proves that a landing succeeded.

## Camera decoding

The receiver originally followed the four byte fragment header documented by [e88pilot](https://github.com/Volonid/e88pilot). The behavior below comes from the local camera sample and decoder tests.

For the recorded 640 × 480 JFIF layout, the receiver corrects one inverted byte per fragment before decoding. It uses the frame number, fragment number and actual packet length. The last fragment is usually shorter than the others. The receiver also checks for unexpected JPEG markers inside this single scan. This handling is limited to type 0x04 with a matching full first packet and JPEG layout. The separate 0x0C path keeps its original behavior. The original UDP payloads in a diagnostic ZIP stay unchanged. Rotation happens only in the display layer.

The receiver tracks up to four interleaved images, checks consecutive fragment numbers and rejects late or incomplete images. It limits decoding to 30 attempts per second. All three preview screens use the same assembler. An optional 640 × 480 fallback can retry a single header discrepancy after two matching successful decodes in the same session.

The offline replay checks row differences on a controlled flat scene to catch banding. Live pictures have no such scene restriction. Missing data can still cause pauses. These tests do not measure live latency or establish performance on the phone.

The optional replay test uses `Liftpad-camera.zip` outside the repository. See [local fixtures](../CONTRIBUTING.md#optional-local-data). The ZIP can contain recoverable camera images.
