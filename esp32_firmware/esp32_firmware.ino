/*
 * VisionStick: ESP32 cane firmware
 *
 * - 3x HC-SR04 ultrasonic sensors (top / middle / bottom) drive a local obstacle alarm.
 * - MPU6050 detects a fall. The alarm beeps for 10 s; a 3 s button hold cancels it, otherwise "SOS" is sent.
 * - A short button press sends "SCAN" so the phone describes the scene.
 * - The phone sends 'L' / 'R' for upcoming turns, which pulse the left / right indicator.
 *
 * Link: Bluetooth Classic SPP, device name "VisionStick".
 * Libraries: ESP32 Arduino core, Adafruit MPU6050, Adafruit Unified Sensor.
 * Wiring: see README.md.
 */

#include "BluetoothSerial.h"
#include <Wire.h>
#include <Adafruit_MPU6050.h>
#include <Adafruit_Sensor.h>

// --- PIN DEFINITIONS ---
// Sensors
#define TRIG_MID 5
#define ECHO_MID 18
#define TRIG_BOT 19
#define ECHO_BOT 21
#define TRIG_TOP 22
#define ECHO_TOP 23

// Inputs/Outputs
#define BUTTON_PIN 4
#define ALARM_PIN  2  // LED or Motor

// Navigation LEDs
#define LEFT_NAV   13 // Left LED
#define RIGHT_NAV  12 // Right LED

// Fall Detection Pins (Custom I2C)
#define I2C_SDA 32
#define I2C_SCL 33

// --- SETTINGS ---
#define DANGER_DIST 10 // Distance in cm to trigger alarm
#define NAV_PULSE_MS 1000         // How long a turn indicator stays on
#define FALL_CONFIRM_MS 1500      // Cane must stay flat this long before it counts as a fall
#define UPRIGHT_CANCEL_MS 1000    // Cane must stay upright this long to auto-cancel a fall
#define SOS_COUNTDOWN_MS 10000    // Time the user has to cancel before SOS is sent

// Objects
BluetoothSerial SerialBT;
Adafruit_MPU6050 mpu;

// Variables
bool mpuActive = false;
bool inFallMode = false;
unsigned long fallStartTime = 0;
bool sosSent = false;
unsigned long navOffAt = 0;       // 0 = no indicator active
unsigned long flatSince = 0;      // 0 = cane not lying flat
unsigned long uprightSince = 0;   // 0 = cane not upright (during fall mode)

void setup() {
  Serial.begin(115200);
  SerialBT.begin("VisionStick"); 
  
  // Setup Sensor Pins
  pinMode(TRIG_MID, OUTPUT); pinMode(ECHO_MID, INPUT);
  pinMode(TRIG_BOT, OUTPUT); pinMode(ECHO_BOT, INPUT);
  pinMode(TRIG_TOP, OUTPUT); pinMode(ECHO_TOP, INPUT);
  
  // Setup Actuators
  pinMode(BUTTON_PIN, INPUT_PULLUP); 
  pinMode(ALARM_PIN, OUTPUT);
  pinMode(LEFT_NAV, OUTPUT);
  pinMode(RIGHT_NAV, OUTPUT);
  
  // Setup MPU6050 (Safe Mode)
  Wire.begin(I2C_SDA, I2C_SCL); 
  
  if (mpu.begin()) {
    Serial.println("MPU6050 Found! SOS System Active.");
    mpuActive = true;
    mpu.setHighPassFilter(MPU6050_HIGHPASS_0_63_HZ);
    mpu.setMotionDetectionThreshold(1);
    mpu.setMotionDetectionDuration(20);
    mpu.setMotionInterrupt(true);
  } else {
    Serial.println("WARNING: MPU6050 Not Found. Ultrasonic will still work.");
    mpuActive = false;
  }
  
  Serial.println("VisionStick System Started.");
}

void loop() {
  // 1. READ SENSORS (Ultrasonic)
  int distMid = getDistance(TRIG_MID, ECHO_MID);
  int distBot = getDistance(TRIG_BOT, ECHO_BOT);
  int distTop = getDistance(TRIG_TOP, ECHO_TOP);

  // 2. REFLEX SYSTEM (Safety)
  // Only alarm if NOT in Fall Mode (Fall Mode has its own beep)
  if (!inFallMode) {
    if ((distMid > 0 && distMid < DANGER_DIST) || 
        (distBot > 0 && distBot < DANGER_DIST) || 
        (distTop > 0 && distTop < DANGER_DIST)) {
      digitalWrite(ALARM_PIN, HIGH); // LED ON
    } else {
      digitalWrite(ALARM_PIN, LOW);  // LED OFF
    }
  }

  // 3. BUTTON LOGIC (Short = Vision | Long = Cancel SOS)
  if (digitalRead(BUTTON_PIN) == LOW) {
    
    unsigned long pressStart = millis();
    bool longPressDetected = false;

    // MEASURE HOW LONG BUTTON IS HELD
    while(digitalRead(BUTTON_PIN) == LOW) {
      if (millis() - pressStart > 3000) { // Held for 3 Seconds
        longPressDetected = true;
        digitalWrite(ALARM_PIN, LOW); // Immediate Feedback: Stop Beeping
        break; 
      }
      delay(10);
    }

    // DECIDE ACTION
    if (longPressDetected) {
       // --- ACTION: LONG PRESS (>3s) ---
       if (inFallMode) {
          Serial.println("SOS Cancelled by 3s Long Press.");
          inFallMode = false;
          digitalWrite(ALARM_PIN, LOW);
          delay(1000); 
       }
    } 
    else {
       // --- ACTION: SHORT CLICK (<3s) ---
       // This runs ALWAYS (Normal Mode OR Fall Mode)
       Serial.println("Short Press: Triggering Vision...");
       SerialBT.println("SCAN"); 
       delay(500); // Prevent double-clicks
    }
  }

  // 4. NAVIGATION SYSTEM
  // Non-blocking: the sensors and the fall timer keep running while an indicator is on.
  while (SerialBT.available()) {
    char cmd = SerialBT.read();
    if (cmd == 'L' || cmd == 'R') {
      digitalWrite(LEFT_NAV, cmd == 'L' ? HIGH : LOW);
      digitalWrite(RIGHT_NAV, cmd == 'R' ? HIGH : LOW);
      navOffAt = millis() + NAV_PULSE_MS;
    }
  }
  if (navOffAt != 0 && (long)(millis() - navOffAt) >= 0) {
    digitalWrite(LEFT_NAV, LOW);
    digitalWrite(RIGHT_NAV, LOW);
    navOffAt = 0;
  }

  // 5. FALL DETECTION SYSTEM
  if (mpuActive) {
    sensors_event_t a, g, temp;
    mpu.getEvent(&a, &g, &temp);

    unsigned long now = millis();
    bool isFlat = abs(a.acceleration.y) < 4.0;   // cane lying down instead of upright
    bool impact = (abs(a.acceleration.x) > 15 || abs(a.acceleration.z) > 15);
    bool upright = abs(a.acceleration.y) > 8.0;

    if (!inFallMode) {
      // A hard impact counts at once. Lying flat must last FALL_CONFIRM_MS,
      // so briefly tilting the cane doesn't start a countdown.
      if (isFlat) { if (flatSince == 0) flatSince = now; }
      else flatSince = 0;

      if (impact || (flatSince != 0 && now - flatSince > FALL_CONFIRM_MS)) {
        Serial.println("FALL DETECTED! Starting Timer...");
        inFallMode = true;
        fallStartTime = now;
        sosSent = false;
        uprightSince = 0;
        flatSince = 0;
      }
    }
    else {
      // FALL MODE: handle the countdown
      unsigned long timeElapsed = now - fallStartTime;

      // Slow warning beep
      if ((timeElapsed / 500) % 2 == 0) digitalWrite(ALARM_PIN, HIGH);
      else digitalWrite(ALARM_PIN, LOW);

      // Auto-cancel if the cane is picked up and held upright (not just bounced upright by the impact)
      if (upright) {
        if (uprightSince == 0) uprightSince = now;
        if (now - uprightSince > UPRIGHT_CANCEL_MS) {
          Serial.println("SOS cancelled: cane picked up.");
          inFallMode = false;
          digitalWrite(ALARM_PIN, LOW);
        }
      } else {
        uprightSince = 0;
      }

      // Time's up: send SOS
      if (inFallMode && timeElapsed > SOS_COUNTDOWN_MS && !sosSent) {
        SerialBT.println("SOS");
        sosSent = true;
        digitalWrite(ALARM_PIN, HIGH); delay(200); digitalWrite(ALARM_PIN, LOW);
      }
    }
  }

  delay(50); // Stability
}

// Helper function to read Ultrasonic Sensors
int getDistance(int trig, int echo) {
  digitalWrite(trig, LOW);
  delayMicroseconds(2);
  digitalWrite(trig, HIGH);
  delayMicroseconds(10);
  digitalWrite(trig, LOW);
  
  long duration = pulseIn(echo, HIGH, 30000); 
  if (duration == 0) return 999; 
  return duration * 0.034 / 2;
}
