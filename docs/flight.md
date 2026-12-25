[Liftpad](../README.md) / [Flight mode](flight.md) / [Bench tools](bench.md) / [Protocol](protocol.md) / [Contributing](../CONTRIBUTING.md)

# Flight mode

Flight mode opens in landscape. The sunset is a practice scene, and the scales show requested input. You can try both layouts with the aircraft powered off. Move a stick and let it center. Liftpad opens no network sockets on this screen until you tap **Connect**.

> [!WARNING]
> Physical flight is unverified. A steady camera feed cannot confirm motor control. A landing command may fail, and right stick movement after a stop has started the motors. Keep the aircraft grounded. For bench work, disconnect the battery before removing all propellers. Never restrain a running drone by hand.

## From practice to a live camera

1. **Controls** saves the Game or RC layout and the lift channel. The initial layout is Game. The initial lift channel follows Tune, normally B. The other vertical channel moves forward and back. Both assignments are unverified. Tune sets the four flight sensitivities and dead zone.
2. **Connect** starts the camera only. Join the drone Wi-Fi with the stock app closed and transmitter off. The HUD shows the incoming image size, frame rate and age of the latest frame in the app. This age excludes camera and transmission delays.
3. **Enable controls** starts a centered stream on the selected controller. If needed, move a stick to select the gamepad and center it. A live picture is required. The camera and controller stay connected after a Land or Stop request.
4. After a Land or Stop request, release the controls. Check that all motors are visibly stationary before selecting **End**. A normal end sends no additional emergency command. Tap **Log** to save your last session's local commands before leaving. Logs exclude images.

### Right stick before takeoff and after Circle

**Treat Live stick as motor control.** The right stick can send movement even when the takeoff flag is clear. The small circle on the HUD shows whether the input stays local or reaches the sender.

* While stopped the circle follows your thumb in gray. **INPUT ONLY** means no deflection is sent. Check that the motors have actually stopped.
* With controls centered, click **R3** once or tap **Live stick**. No need to hold a button. A new movement on the right stick drives both recorded channels directly. You can repeat movements without another click. The HUD shows the local A and C values. Motor response and recovery cannot be inferred from these values.
* Direct input maps X to A (86 to 170) and inverted Y to C (1 to 255). B and D stay at 128. This matches the ranges in the recording, independently of flight layout, sensitivity and lift selection. C may operate the throttle. No gesture is synthesized, no handshake is replayed and no takeoff flag is added.
* Center the stick to return the channels to neutral. Circle interrupts immediately and latches the output back to neutral after its stop burst. Input already held through the stop cannot restart movement. A fresh R3 click or Live stick tap is required to leave emergency stop. Cross remains available during direct control.

![Right stick input in offline practice](flight-stick.png)

### DualSense in Flight mode

| Input | Function |
| --- | --- |
| Hold Triangle | Request takeoff from standby, Live stick or after a completed Land. Center both sticks and release the triggers. A fresh hold of 680 ms is required. |
| Game layout | Left stick moves, right horizontal turns, R2 requests lift and L2 descent. |
| RC layout | Right stick moves, left horizontal turns, left vertical requests lift or descent. R2 and L2 override left stick lift. |
| Both triggers | Center the lift request in either flight layout. |
| R3 | Select direct right stick before launch or after a completed Land or Stop. Only the right stick drives A and C in this mode. |
| Cross | Request landing. A tap sends one burst. Hold through it for one extra burst, or tap again to retry. |
| Circle or red STOP | Immediate emergency request that can cut motor power in the air. A different controller can also stop the motors. |
| Hold L1 | Half sensitivity in Game or RC flight |
| R1 | Request a camera switch. The drone supplies no lens ID. |
| Square | Minimal HUD. The separate Signal lab assigns Square to its selected experiment. |
| D-pad up / down / right | Fit or fill, rotate 180 degrees, toggle contrast boost |
| L3 / D-pad left then left stick | Offline headless example / offline roll preview |

### Camera and interruptions

Flight mode draws the corrected camera frame at its original aspect ratio. Fill crops to the display. Fit shows the entire image. The receiver keeps only the newest complete JPEG waiting to decode. Changing lenses clears partial images, queued frames and decoder state. Frame reception, decoding and controls run independently. A display adjustment cannot restore detail the camera did not capture.

* The controller stream targets 25 updates per second. After a second without fresh analog input the flight axes center, including on devices that stop reporting a steady hold. Move the control again to refresh it.
* An image ages out after 600 ms. The HUD blanks and the sender centers the axes. Recenter the controls after losing video. If the image expires during direct right stick control or the takeoff burst, Liftpad immediately requests landing. During piloting it requests landing after three continuous seconds without fresh video. A delayed control loop can also trigger landing.
* Back requests landing during a run. On loss of focus, controller, app responsiveness or Wi-Fi, the app tries to send Land over its existing bound socket before closing. An emergency stop takes priority. No automatic six-second cutoff or automatic restart runs in Flight mode. Delivery is impossible to guarantee after a disconnect.
* **Triggers** and **Bench test** are separate, propeller-free tools with different interruption behavior. Never use their stop routines in flight.

### Signal lab

From camera-only view, **Lab** offers one centered test per connection. Both signals were observed in the stock app. Their names are provisional. With all propellers removed and the aircraft level, choose **Correct** or **Headless**. After a centered input, hold Square at the prompt to request the chosen signal for 25 packets. Circle overrides it. The lab cannot send takeoff, stick movement or a roll. Disconnect after the test and reset the aircraft before using other modes. A local send gives no confirmation of the effect.
