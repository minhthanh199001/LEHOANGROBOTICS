#include "LiftPanel.h"

#include <Arduino.h>
#include <Wire.h>

namespace {
constexpr uint8_t kSda = 8;
constexpr uint8_t kScl = 18;
constexpr uint8_t kInputAddress = 0x22;
constexpr uint8_t kSharedAddress = 0x25;
constexpr uint8_t kOutputAddress = 0x24;
constexpr uint8_t kOutputCount = 24;
constexpr uint8_t kDoorOutput = kOutputCount;
constexpr uint16_t kAllHigh = 0xFFFF;
constexpr uint32_t kPollMs = 20;
constexpr uint32_t kSampleFreshMs = 150;
constexpr uint32_t kOffRetryMs = 250;
constexpr uint32_t kRequestLeaseMs = 1000;
constexpr uint32_t kBenchStartTimeoutMs = 150;
constexpr uint32_t kBenchPulseMs = 1000;
constexpr uint32_t kManualFloorPulseMs = 350;

bool elapsedAtLeast(uint32_t now, uint32_t since, uint32_t interval) {
  // A caller can sample the clock just before another task updates a timestamp.
  const uint32_t elapsed = now - since;
  return elapsed <= 0x7FFFFFFFu && elapsed >= interval;
}

bool writePorts(uint8_t address, uint16_t ports) {
  Wire.beginTransmission(address);
  Wire.write(static_cast<uint8_t>(ports));
  Wire.write(static_cast<uint8_t>(ports >> 8));
  return Wire.endTransmission() == 0;
}

bool readPorts(uint8_t address, uint16_t &ports) {
  if (Wire.requestFrom(address, size_t{2}) != 2) return false;
  const uint16_t low = Wire.read();
  const uint16_t high = Wire.read();
  ports = low | (high << 8);
  return true;
}

uint32_t inputMask(uint8_t input) {
  return input >= 1 && input <= 24 ? uint32_t{1} << (input - 1) : 0;
}

bool writeOutputOn(uint8_t output) {
  const bool shared = output <= 8;
  const uint8_t bit = shared ? output + 7 : output - 9;
  // The shared expander's low byte stays high so DI17–24 remain inputs.
  const uint16_t ports = kAllHigh ^ (uint16_t{1} << bit);
  return writePorts(shared ? kSharedAddress : kOutputAddress, ports);
}
}  // namespace

LiftPanel::LiftPanel(LiftInputs pins, bool enablePhysicalOutputs, bool enableBenchTests,
                     bool enableManualFloorButtons)
    : pins_(pins),
      enablePhysicalOutputs_(enablePhysicalOutputs && !enableBenchTests),
      enableBenchTests_(enableBenchTests && !enablePhysicalOutputs),
      enableManualFloorButtons_(enableManualFloorButtons && !enablePhysicalOutputs && !enableBenchTests) {
  feedback_.configured = hasCompleteLiftInputMap(pins_);
}

bool LiftPanel::begin() {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (busReady_ || faultLatched_) return busReady_ && !faultLatched_;
  busReady_ = Wire.begin(kSda, kScl, 100000);
  if (!busReady_) {
    faultLatched_ = true;
    return false;
  }
  Wire.setTimeOut(10);
  const uint32_t now = millis();
  if (!writeAllOff(now)) {
    faultLatched_ = true;
    return false;
  }
  lastReadAt_ = now;
  if (!writePorts(kInputAddress, kAllHigh) || !sampleFeedback()) latchFault(now);
  return !faultLatched_;
}

bool LiftPanel::sampleFeedback() {
  uint16_t first = 0;
  uint16_t shared = 0;
  if (!readPorts(kInputAddress, first) || !readPorts(kSharedAddress, shared)) return false;

  // Normalize the expander bit order so bit 0 corresponds to DI1.
  const uint32_t open = (first >> 8) | ((first & 0xFFu) << 8) | ((shared & 0xFFu) << 16);
  const uint32_t closed = open ^ 0xFFFFFFu;
  input8_ = (closed & inputMask(kDoorTelemetryInput)) ? Input8State::On : Input8State::Off;
  lastSampleAt_ = millis();
  // Confirm a closed contact on two samples and clear it on the first open sample.
  assertedInputs_ = closed & (assertedInputs_ | previousSample_);
  previousSample_ = closed;
  feedback_.stopped = assertedInputs_ & inputMask(pins_.stopped);
  feedback_.doorOpen = assertedInputs_ & inputMask(pins_.doorOpen);
  feedback_.doorClosed = assertedInputs_ & inputMask(pins_.doorClosed);
  feedback_.thresholdClear = assertedInputs_ & inputMask(pins_.thresholdClear);
  feedback_.cabinClear = assertedInputs_ & inputMask(pins_.cabinClear);
  feedback_.permit = assertedInputs_ & inputMask(pins_.permit);
  const bool doorOpen = closed & inputMask(pins_.doorOpen);
  const bool doorClosed = closed & inputMask(pins_.doorClosed);
  feedback_.valid = !(doorOpen && doorClosed);
  return true;
}

bool LiftPanel::writeAllOff(uint32_t now) {
  lastOffAttemptAt_ = now;
  const bool sharedOff = writePorts(kSharedAddress, kAllHigh);
  const bool otherOff = writePorts(kOutputAddress, kAllHigh);
  outputsOff_ = sharedOff && otherOff;
  return outputsOff_;
}

void LiftPanel::endPulse(uint32_t now) {
  if (activeOutput_) {
    if (activeOutput_ != kDoorOutput) {
      waitingOff_ = true;
      offStartedAt_ = now;
    }
    activeOutput_ = 0;
  }
  if (!writeAllOff(now)) {
    faultLatched_ = true;
    requestedOutput_ = 0;
    benchOutput_ = 0;
    benchRepeat_ = false;
    benchCompleted_ = false;
    feedback_.valid = false;
  }
}

void LiftPanel::latchFault(uint32_t now) {
  faultLatched_ = true;
  feedback_.valid = false;
  requestedOutput_ = 0;
  benchOutput_ = 0;
  benchRepeat_ = false;
  benchCompleted_ = false;
  endPulse(now);
}

bool LiftPanel::permitsOutput(uint8_t output) const {
  if (!output || !enablePhysicalOutputs_ || !feedback_.configured || !feedback_.valid || !feedback_.permit) {
    return false;
  }
  if (output == kDoorOutput) return feedback_.stopped;
  return feedback_.doorClosed && feedback_.thresholdClear && (!requireCabinClear_ || feedback_.cabinClear);
}

void LiftPanel::tick(uint32_t now, uint32_t onMs, uint32_t offMs) {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (!busReady_) return;
  if (faultLatched_) {
    if (!outputsOff_ && elapsedAtLeast(now, lastOffAttemptAt_, kOffRetryMs)) writeAllOff(now);
    return;
  }
  const bool leaseRequired = requestedOutput_ || (benchRepeat_ && benchOutput_);
  if (leaseRequired && elapsedAtLeast(now, requestRenewedAt_, kRequestLeaseMs)) {
    latchFault(now);
    return;
  }

  const bool benchOneShot = enableBenchTests_ && !benchRepeat_;
  const bool timingValid = onMs != 0 && offMs != 0;
  const uint8_t requested = enableBenchTests_ ? benchOutput_ : requestedOutput_;
  const uint8_t desiredOutput = enableManualFloorButtons_ ? activeOutput_ : requested;
  const bool timedOutput = benchOneShot || activeOutput_ != kDoorOutput;
  const bool pulseFinished = timedOutput && ((!benchOneShot && !enableManualFloorButtons_ && !timingValid) ||
                                             elapsedAtLeast(now, pulseStartedAt_, pulseDuration_));
  if (activeOutput_ && (activeOutput_ != desiredOutput || pulseFinished)) {
    if (benchOneShot) benchOutput_ = 0;
    endPulse(now);
    if (faultLatched_) return;
    if (benchOneShot && pulseFinished) benchCompleted_ = true;
  }

  if (elapsedAtLeast(now, lastReadAt_, kPollMs)) {
    lastReadAt_ = now;
    if (!sampleFeedback()) {
      latchFault(now);
      return;
    }
  }

  if (waitingOff_ && elapsedAtLeast(now, offStartedAt_, offMs)) waitingOff_ = false;
  // Native button presses start only through pressManualFloorButton().
  if (enableManualFloorButtons_) return;
  if (enableBenchTests_) {
    if (!benchOutput_) return;
    if (benchOneShot && !activeOutput_ && elapsedAtLeast(now, benchRequestedAt_, kBenchStartTimeoutMs)) {
      benchOutput_ = 0;
      return;
    }
  } else if (!permitsOutput(desiredOutput)) {
    if (activeOutput_) endPulse(now);
    return;
  }
  const bool waitingToStart = !benchOneShot && desiredOutput != kDoorOutput && (waitingOff_ || !timingValid);
  if (activeOutput_ || waitingToStart) return;

  if (!writeOutputOn(desiredOutput)) {
    latchFault(now);
    return;
  }
  outputsOff_ = false;
  activeOutput_ = desiredOutput;
  pulseStartedAt_ = benchOneShot ? millis() : now;
  pulseDuration_ = benchOneShot ? kBenchPulseMs : onMs;
}

void LiftPanel::request(uint8_t floor, bool holdDoor, FloorRequest source) {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (faultLatched_ || enableBenchTests_ || enableManualFloorButtons_) return;
  const uint32_t now = millis();
  if ((!floor && !holdDoor) || floor >= kDoorOutput || (holdDoor && (floor || source == FloorRequest::Manual))) {
    releaseLocked(now);
    return;
  }
  if (requestedOutput_ && elapsedAtLeast(now, requestRenewedAt_, kRequestLeaseMs)) {
    latchFault(now);
    return;
  }
  requestedOutput_ = holdDoor ? kDoorOutput : floor;
  requireCabinClear_ = source == FloorRequest::Manual;
  requestRenewedAt_ = now;
}

void LiftPanel::release() {
  const std::lock_guard<std::mutex> lock(mutex_);
  releaseLocked(millis());
}

bool LiftPanel::allOutputsOff() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (!busReady_ || faultLatched_ || !outputsOff_ || requestedOutput_ || benchOutput_ || activeOutput_) {
    return false;
  }
  uint16_t shared = 0;
  uint16_t outputs = 0;
  // The shared expander's low byte is DI17–24; only its high byte commands outputs.
  return readPorts(kSharedAddress, shared) && (shared & 0xFF00u) == 0xFF00u &&
         readPorts(kOutputAddress, outputs) && outputs == kAllHigh;
}

bool LiftPanel::manualFloorButtonReadyLocked() const {
  return enableManualFloorButtons_ && hasFreshInputsLocked() && outputsOff_ && !activeOutput_ && !waitingOff_;
}

bool LiftPanel::manualFloorButtonReady() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return manualFloorButtonReadyLocked();
}

bool LiftPanel::pressManualFloorButton(uint8_t floor) {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (!floor || floor >= kDoorOutput || !manualFloorButtonReadyLocked()) return false;
  const uint32_t now = millis();
  if (!writeOutputOn(floor)) {
    latchFault(now);
    return false;
  }
  outputsOff_ = false;
  activeOutput_ = floor;
  pulseStartedAt_ = now;
  pulseDuration_ = kManualFloorPulseMs;
  return true;
}

void LiftPanel::releaseLocked(uint32_t now) {
  requestedOutput_ = 0;
  requireCabinClear_ = false;
  benchOutput_ = 0;
  benchRepeat_ = false;
  if (busReady_ && !faultLatched_ && !outputsOff_) endPulse(now);
}

bool LiftPanel::startBenchPulse(uint8_t channel, uint32_t now) {
  return queueBenchOutput(channel, now, false);
}

bool LiftPanel::startBenchFloor(uint8_t floor, uint32_t now) {
  return floor < kDoorOutput && queueBenchOutput(floor, now, true);
}

void LiftPanel::renewBenchFloor(uint32_t now) {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (!benchRepeat_ || !benchOutput_) return;
  if (elapsedAtLeast(now, requestRenewedAt_, kRequestLeaseMs)) {
    latchFault(now);
    return;
  }
  requestRenewedAt_ = now;
}

bool LiftPanel::queueBenchOutput(uint8_t channel, uint32_t now, bool repeat) {
  const std::lock_guard<std::mutex> lock(mutex_);
  const uint32_t current = millis();
  if (!enableBenchTests_ || !busReady_ || faultLatched_ || !outputsOff_ || benchOutput_ ||
      channel < 1 || channel > kOutputCount ||
      elapsedAtLeast(current, lastSampleAt_, kSampleFreshMs) ||
      elapsedAtLeast(current, now, kBenchStartTimeoutMs)) return false;
  benchOutput_ = channel;
  benchRepeat_ = repeat;
  benchRequestedAt_ = now;
  requestRenewedAt_ = now;
  benchCompleted_ = false;
  return true;
}

void LiftPanel::stopBenchPulse() {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (enableBenchTests_ && benchOutput_) releaseLocked(millis());
}

bool LiftPanel::benchPulseActive() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return benchOutput_ != 0;
}

bool LiftPanel::benchPulseCompleted() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return benchCompleted_;
}

bool LiftPanel::hasFreshInputsLocked() const {
  return busReady_ && !faultLatched_ && !elapsedAtLeast(millis(), lastSampleAt_, kSampleFreshMs);
}

LiftFeedback LiftPanel::feedback() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  LiftFeedback snapshot = feedback_;
  snapshot.valid = snapshot.valid && hasFreshInputsLocked();
  return snapshot;
}

Input8State LiftPanel::input8() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return hasFreshInputsLocked() ? input8_ : Input8State::Unknown;
}

bool LiftPanel::healthy() const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return busReady_ && !faultLatched_;
}

bool LiftPanel::outputActive(uint8_t channel) const {
  const std::lock_guard<std::mutex> lock(mutex_);
  return channel && busReady_ && !faultLatched_ && activeOutput_ == channel;
}

bool LiftPanel::readDoorOutput(bool &active) const {
  const std::lock_guard<std::mutex> lock(mutex_);
  if (!hasFreshInputsLocked()) return false;
  active = activeOutput_ == kDoorOutput;
  return true;
}
