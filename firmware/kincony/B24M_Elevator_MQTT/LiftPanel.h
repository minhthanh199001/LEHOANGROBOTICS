#pragma once

#include <mutex>
#include <stdint.h>

struct LiftInputs {
  uint8_t stopped, doorOpen, doorClosed, thresholdClear, cabinClear, permit;
};

constexpr uint8_t kDoorTelemetryInput = 8;

constexpr bool hasCompleteLiftInputMap(LiftInputs pins) {
  const uint8_t inputs[] = {pins.stopped, pins.doorOpen, pins.doorClosed,
                            pins.thresholdClear, pins.cabinClear, pins.permit};
  uint32_t assigned = 0;
  for (uint8_t input : inputs) {
    if (input < 1 || input > 24) return false;
    if (input == kDoorTelemetryInput && pins.doorOpen != kDoorTelemetryInput) return false;
    const uint32_t mask = uint32_t{1} << (input - 1);
    if (assigned & mask) return false;
    assigned |= mask;
  }
  return true;
}

enum class Input8State : uint8_t { Unknown, Off, On };

struct LiftFeedback {
  bool valid, configured, stopped, doorOpen, doorClosed, thresholdClear, cabinClear, permit;
};

class LiftPanel {
 public:
  enum class FloorRequest : uint8_t { RobotTrip, Manual };

  LiftPanel(LiftInputs pins, bool enablePhysicalOutputs, bool enableBenchTests = false,
            bool enableManualFloorButtons = false);
  bool begin();
  void tick(uint32_t now, uint32_t onMs, uint32_t offMs);
  void request(uint8_t floor, bool holdDoor, FloorRequest source = FloorRequest::RobotTrip);
  void release();
  bool allOutputsOff() const;
  bool manualFloorButtonsEnabled() const { return enableManualFloorButtons_; }
  bool manualFloorButtonReady() const;
  bool pressManualFloorButton(uint8_t floor, uint32_t onMs);
  bool startBenchPulse(uint8_t channel, uint32_t now);
  bool startBenchFloor(uint8_t floor, uint32_t now);
  void renewBenchFloor(uint32_t now);
  void stopBenchPulse();
  bool benchPulseActive() const;
  bool benchPulseCompleted() const;
  LiftFeedback feedback() const;
  Input8State input8() const;
  bool healthy() const;
  bool outputActive(uint8_t channel) const;
  bool readDoorOutput(bool &active) const;

 private:
  bool sampleFeedback();
  bool hasFreshInputsLocked() const;
  bool manualFloorButtonReadyLocked() const;
  void releaseLocked(uint32_t now);
  bool writeAllOff(uint32_t now);
  void endPulse(uint32_t now);
  void latchFault(uint32_t now);
  bool permitsOutput(uint8_t output) const;
  bool queueBenchOutput(uint8_t channel, uint32_t now, bool repeat);

  const LiftInputs pins_;
  const bool enablePhysicalOutputs_;
  const bool enableBenchTests_;
  const bool enableManualFloorButtons_;
  mutable std::mutex mutex_;
  LiftFeedback feedback_{};
  Input8State input8_ = Input8State::Unknown;
  bool busReady_ = false;
  bool faultLatched_ = false;
  bool outputsOff_ = false;
  bool waitingOff_ = false;
  bool benchCompleted_ = false;
  bool benchRepeat_ = false;
  bool requireCabinClear_ = false;
  uint8_t requestedOutput_ = 0;
  uint8_t benchOutput_ = 0;
  uint8_t activeOutput_ = 0;
  uint32_t previousSample_ = 0;
  uint32_t assertedInputs_ = 0;
  uint32_t lastReadAt_ = 0;
  uint32_t lastSampleAt_ = 0;
  uint32_t lastOffAttemptAt_ = 0;
  uint32_t requestRenewedAt_ = 0;
  uint32_t benchRequestedAt_ = 0;
  uint32_t pulseStartedAt_ = 0;
  uint32_t pulseDuration_ = 0;
  uint32_t offStartedAt_ = 0;
};
