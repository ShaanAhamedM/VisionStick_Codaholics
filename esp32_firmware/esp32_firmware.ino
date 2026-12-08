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

// Objects
BluetoothSerial SerialBT;
Adafruit_MPU6050 mpu;

// Variables
bool mpuActive = false;
bool inFallMode = false;
unsigned long fallStartTime = 0;
bool sosSent = false;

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
  if (SerialBT.available()) {
    char cmd = SerialBT.read();
    if (cmd == 'L') {
      digitalWrite(LEFT_NAV, HIGH); delay(1000); digitalWrite(LEFT_NAV, LOW);
    }
    else if (cmd == 'R') {
      digitalWrite(RIGHT_NAV, HIGH); delay(1000); digitalWrite(RIGHT_NAV, LOW);
    }
  }

  // 5. FALL DETECTION SYSTEM
  if (mpuActive) {
    sensors_event_t a, g, temp;
    mpu.getEvent(&a, &g, &temp);

    if (!inFallMode) {
      // CHECK FOR FALL
      bool isFlat = abs(a.acceleration.y) < 4.0; 
      bool impact = (abs(a.acceleration.x) > 15 || abs(a.acceleration.z) > 15);

      if (isFlat || impact) {
        Serial.println("FALL DETECTED! Starting Timer...");
        inFallMode = true;
        fallStartTime = millis();
        sosSent = false;
      }
    } 
    else {
      // WE ARE FALLING: Handle Countdown
      unsigned long timeElapsed = millis() - fallStartTime;

      // Slow Warning Beep
      if ((timeElapsed / 500) % 2 == 0) digitalWrite(ALARM_PIN, HIGH);
      else digitalWrite(ALARM_PIN, LOW);

      // Auto-Cancel if picked up
      if (abs(a.acceleration.y) > 8.0) {
         inFallMode = false;
         digitalWrite(ALARM_PIN, LOW);
      }

      // Time's up: SEND SOS
      if (timeElapsed > 10000 && !sosSent) {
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
