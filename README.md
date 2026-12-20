# VisionStick

**An AI-powered smart cane for blind and low-vision users.** An ESP32 on the cane senses obstacles and falls; an Android app sees the scene with on-device object detection and Gemini, speaks it aloud, relays Google Maps turns to the cane, and texts an emergency contact with the user's location after a fall.

🏆 **Hackathon winner (January 2026)**, built by Team **Codaholics**.

![Android](https://img.shields.io/badge/Android-API%2024%2B-3DDC84?logo=android&logoColor=white)
![Java](https://img.shields.io/badge/Java-11-orange)
![ESP32](https://img.shields.io/badge/ESP32-Arduino-E7352C?logo=espressif&logoColor=white)
![TensorFlow Lite](https://img.shields.io/badge/TensorFlow%20Lite-EfficientDet--Lite0-FF6F00?logo=tensorflow&logoColor=white)
![Gemini](https://img.shields.io/badge/Gemini-scene%20description-4285F4?logo=googlegemini&logoColor=white)
![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)

---

## Features

| | Feature | How it works |
|---|---|---|
| 🦯 | **Obstacle reflex** | Three ultrasonic sensors (head, waist and ground level) trigger the cane's alarm when something is closer than 10 cm. Works with no phone at all. |
| 👁️ | **Live obstacle announcements** | An on-device EfficientDet-Lite0 model (TFLite, COCO) spots people, vehicles, furniture and more, and says *"person ahead"* or *"chair on your left"*, with rate limiting so it never chatters. Works offline. |
| 🧠 | **"What's in front of me?"** | One press of the cane's button (or a voice command, or a tap) sends the camera frame to Gemini, which warns about hazards first and then describes the scene in a short spoken sentence. |
| 🧭 | **Turn-by-turn on the cane** | Start directions in Google Maps. The app reads the turn notifications, pulses the cane's left or right indicator and announces the turn, so the user can feel each turn in noisy traffic. |
| 🆘 | **Fall detection + SOS** | An MPU6050 on the cane detects a fall and beeps for 10 seconds (a 3-second button hold, or picking the cane back up, cancels it). If nobody cancels, the phone gets a fresh GPS fix and texts the emergency contact a Google Maps link to the user's location. |
| 🎙️ | **Voice control** | Tap anywhere on the home screen and say *"what's in front of me"*, *"navigate"*, *"connect"* or *"help"*. |
| ♿ | **Accessible UI** | High-contrast, large targets, TalkBack labels, and spoken feedback for every action. |

## How it works

```mermaid
flowchart LR
    subgraph Cane["Cane (ESP32)"]
        US[3x HC-SR04<br/>ultrasonic] --> MCU((ESP32))
        IMU[MPU6050<br/>fall sensor] --> MCU
        BTN[Push button] --> MCU
        MCU --> BUZ[Alarm / buzzer]
        MCU --> NAV[Left / right<br/>indicators]
    end

    subgraph Phone["Android app"]
        MA[MainActivity<br/>Bluetooth · voice · SOS]
        VA[VisionActivity<br/>CameraX]
        ML[MapsListener<br/>notification reader]
        TF[TFLite<br/>EfficientDet-Lite0]
        TTS[[Text-to-speech]]
    end

    MCU -- "SCAN / SOS" --> MA
    MA -- "L / R" --> MCU
    MA --> VA
    VA --> TF --> TTS
    VA -- frame --> GEM[(Gemini API)] -- description --> TTS
    GM[Google Maps] -- turn notification --> ML --> MA
    MA -- "SMS + location" --> EC[Emergency contact]
```

**Bluetooth protocol** (Classic SPP, device name `VisionStick`):

| Direction | Message | Meaning |
|---|---|---|
| Cane → phone | `SCAN\n` | Button short-press: describe the scene |
| Cane → phone | `SOS\n` | Fall detected and not cancelled within 10 s |
| Phone → cane | `L` / `R` | Upcoming left / right turn: pulse that indicator |

## Repository layout

```
app/src/main/java/com/codaholics/visionstick/
├── MainActivity.java       # Home screen: Bluetooth link, voice commands, navigation relay, SOS
├── VisionActivity.java     # Camera: on-device obstacle detection + Gemini scene description
├── MapsListener.java       # Reads Google Maps / Waze turn notifications
├── NavParser.java          # Notification text -> L / R          (unit-tested)
├── ObstacleAnnouncer.java  # Which detections to speak, and when  (unit-tested)
└── SosMessage.java         # SOS text + phone number validation   (unit-tested)
app/src/main/assets/model.tflite   # EfficientDet-Lite0 (COCO) with label metadata
esp32_firmware/esp32_firmware.ino  # Cane firmware
```

## Hardware

| Part | Qty |
|---|---|
| ESP32 dev board (original ESP32; it needs Bluetooth Classic, which the S3/C3 don't have) | 1 |
| HC-SR04 ultrasonic sensor | 3 |
| MPU6050 accelerometer / gyroscope | 1 |
| Push button | 1 |
| Buzzer or vibration motor (with driver transistor) | 1 |
| LEDs or vibration motors for left / right | 2 |

**Wiring**

| Signal | ESP32 pin |
|---|---|
| Ultrasonic (middle): TRIG / ECHO | 5 / 18 |
| Ultrasonic (bottom): TRIG / ECHO | 19 / 21 |
| Ultrasonic (top): TRIG / ECHO | 22 / 23 |
| Button (to GND, internal pull-up) | 4 |
| Alarm (buzzer / motor) | 2 |
| Left indicator | 13 |
| Right indicator | 12 |
| MPU6050 SDA / SCL | 32 / 33 |

> HC-SR04 ECHO outputs 5 V. Use a voltage divider (for example 1 kΩ / 2 kΩ) before the ESP32's 3.3 V inputs.

## Getting started

### 1. Flash the cane

1. Install the [Arduino IDE](https://www.arduino.cc/en/software) and the **esp32** board package by Espressif.
2. Install the libraries **Adafruit MPU6050** and **Adafruit Unified Sensor** from the Library Manager.
3. Open `esp32_firmware/esp32_firmware.ino`, select your ESP32 board and port, then upload.
4. On the phone, pair with the Bluetooth device **VisionStick**.

### 2. Build the app

Requirements: the latest stable Android Studio (the project uses AGP 8.13), JDK 17+, and an Android 7.0+ phone with Bluetooth.

1. Get a free Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey).
2. Add it to `local.properties` in the project root. This file is git-ignored, so keys never reach the repo.

   ```properties
   GEMINI_API_KEY=your_key_here
   # Optional:
   # GEMINI_MODEL=gemini-flash-latest
   # EMERGENCY_PHONE=+911234567890   # default SOS contact; can also be set in the app
   ```

3. Build and install:

   ```bash
   ./gradlew installDebug
   ```

### 3. First run

1. Grant the camera, microphone, location, SMS and Bluetooth permissions.
2. **Long-press the SOS button** to set the emergency contact.
3. Tap **Navigate** once and allow **Notification access** for VisionStick (this is how it reads Google Maps turns).
4. Optional: allow **Display over other apps**, so the cane's button can open the camera while the phone is locked into another app.

## Tests

```bash
./gradlew testDebugUnitTest   # unit tests: navigation parsing, obstacle announcements, SOS message
./gradlew lintDebug
```

## Privacy

- Obstacle detection runs entirely on the phone.
- A camera frame is sent to Gemini only when the user asks for a scene description.
- The emergency number is stored only on the device.
- Notification access is used only to read turn instructions from Google Maps and Waze. All other notifications are ignored.

## Team

Built by **Team Codaholics**.

## License

[MIT](LICENSE)
