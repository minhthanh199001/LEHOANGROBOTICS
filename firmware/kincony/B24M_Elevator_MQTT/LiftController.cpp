#include "LiftController.h"

#include <psa/crypto.h>

#include "TimingWeb.h"

using namespace LiftProtocol;

namespace {
constexpr uint32_t kJournalMagic = 0x4c483101;
constexpr uint32_t kConnectTimeoutMs = 20000;
constexpr uint32_t kSubscriptionTimeoutMs = 15000;
constexpr uint32_t kBindingTimeoutMs = 35000;
constexpr uint32_t kBrokerAckTimeoutMs = 15000;
constexpr uint32_t kManualFloorLeaseMs = 7000;
constexpr uint32_t kManualFloorSubRetryMs = 15000;
constexpr uint32_t kStableSessionMs = 30000;
constexpr uint32_t kMaxRetryMs = 30000;
constexpr int64_t kMessageAgeMs = 10000;
// Keep the challenge valid for its full response window on a slow bridge.
constexpr uint32_t kBindingRetryMs = kMessageAgeMs + 1000;
const char kBindingTopic[] = "config/bindings";
const char kBindingRequestTopic[] = "config/binding-request";
const char kBenchPulseTopic[] = "config/bench-pulse";
const char kManualFloorTopic[] = "config/manual-floor";

void robotTopic(char (&out)[80], const char *robotId, const char *direction) {
  snprintf(out, sizeof(out), "robots/%s/%s", robotId, direction);
}
}  // namespace

LiftController::LiftController(const LiftConfig &config, LiftPanel &panel, Stream &log, TimingWeb *timing)
    : config_(config), panel_(panel), log_(log), timing_(timing) {}

void LiftController::begin() {
  settingsOk_ = identifier(config_.moduleId) && identifier(config_.storeId) &&
                identifier(config_.elevatorId) && config_.brokerUser[0] && config_.brokerPassword[0] &&
                psa_crypto_init() == PSA_SUCCESS;
  snprintf(base_, sizeof(base_), "lh/elevator/v1/stores/%s/elevators/%s", config_.storeId, config_.elevatorId);
  if (!settingsOk_) log_.println("Set device IDs and MQTT credentials in the sketch.");

  persistenceOk_ = storage_.begin("lift-v1", false, "lift_state");
  if (!persistenceOk_) {
    log_.println("ERR journal: cannot open lift_state partition.");
    return;
  }

  const auto saveIdentity = [this]() {
    copy(journal_.moduleId, config_.moduleId);
    copy(journal_.storeId, config_.storeId);
    copy(journal_.elevatorId, config_.elevatorId);
    return persist();
  };
  if (!storage_.isKey("journal")) {
    if (settingsOk_) {
      journal_.magic = kJournalMagic;
      saveIdentity();
    } else {
      persistenceOk_ = false;
    }
    return;
  }

  if (storage_.getBytes("journal", &journal_, sizeof(journal_)) != sizeof(journal_) ||
      journal_.magic != kJournalMagic ||
      !memchr(journal_.moduleId, '\0', sizeof(journal_.moduleId)) ||
      !memchr(journal_.storeId, '\0', sizeof(journal_.storeId)) ||
      !memchr(journal_.elevatorId, '\0', sizeof(journal_.elevatorId))) {
    persistenceOk_ = false;
    log_.println("ERR journal: unreadable or incompatible history; retained.");
    return;
  }

  if (!same(journal_.moduleId, config_.moduleId) || !same(journal_.storeId, config_.storeId) ||
      !same(journal_.elevatorId, config_.elevatorId)) {
    bool empty = journal_.nextOrder == 0;
    for (const Trip &trip : journal_.trips) {
      empty &= trip.stage == Stage::Unused && trip.rev == 0 && trip.order == 0 &&
               !trip.robotId[0] && !trip.requestId[0] && !trip.tripId[0];
    }
    for (const AckRecord &ack : journal_.acks) {
      empty &= !ack.msgId[0] && !ack.ackId[0] && ack.acceptedAt == 0 && ack.snapshot.stage == Stage::Unused;
    }
    if (!empty || !settingsOk_) {
      persistenceOk_ = false;
      log_.println("ERR journal: identity differs; previous data retained.");
      return;
    }
    if (saveIdentity()) log_.println("Journal: empty history rebound to configured cabin.");
  }
  if (persistenceOk_) {
    if (Trip *trip = activeTrip()) {
      interruptedNativePickup_ = isNativePickup(*trip);
      if (!interruptedNativePickup_) changeStage(*trip, Stage::Recovery, Reason::PositionUncertain);
    }
  }
}

bool LiftController::persist() {
  if (!persistenceOk_) return false;
  if (storage_.putBytes("journal", &journal_, sizeof(journal_)) == sizeof(journal_)) return true;
  persistenceOk_ = false;
  panel_.release();
  log_.println("ERR journal commit. Outputs released.");
  return false;
}

void LiftController::observeFloor(uint64_t number, uint32_t now) {
  lastRfidDec_ = number;
  if (number < 1 || number > 23) {
    floor_ = 0;
    floorConfirmed_ = false;
    floorStable_ = false;
    return;
  }
  floorConfirmed_ = floor_ == number && now - lastFloorAt_ <= kFloorFreshMs;
  if (!floorConfirmed_) {
    floorSeenSince_ = now;
    floorStable_ = false;
  } else if (now - floorSeenSince_ > kRfidStableMs) {
    floorStable_ = true;
  }
  floor_ = number;
  lastFloorAt_ = now;
}

void LiftController::tick(uint32_t now, bool networkReady, bool clockReady) {
  now_ = now;
  if (clockReady && interruptedNativePickup_) {
    interruptedNativePickup_ = false;
    if (Trip *trip = activeTrip()) changeStage(*trip, Stage::Skipped, Reason::RobotLinkLost);
  }
  // Discard stale position data before millis() can make an old sample appear fresh again.
  if (floor_ && now - lastFloorAt_ > kFloorFreshMs) {
    floor_ = 0;
    floorConfirmed_ = false;
    floorStable_ = false;
  }
  if (!networkReady || !clockReady || transportFault_) {
    if (hasClient_) disconnect(!networkReady ? "NETWORK_LOST" : !clockReady ? "CLOCK_INVALID" : transportFault_);
    return;
  }
  if (!hasClient_) {
    if (settingsOk_ && (!connectionAttempts_ || static_cast<int32_t>(now_ - reconnectAt_) >= 0)) startLink();
    return;
  }
  if (online_ && !brokerAlive()) {
    disconnect("PUBACK_TIMEOUT");
    return;
  }
  for (uint8_t count = 0; count < 6 && mqtt_.poll(event_); ++count) {
    handleEvent();
    if (transportFault_) {
      disconnect(transportFault_);
      return;
    }
  }
  if (!connected_ && now_ - connectStartedAt_ >= kConnectTimeoutMs) {
    disconnect("CONNECT_TIMEOUT");
    return;
  }
  if (connected_ && !bindingSubscribed_ && now_ - linkPhaseAt_ >= kSubscriptionTimeoutMs) {
    disconnect("BINDING_SUBACK_TIMEOUT");
    return;
  }
  if (bindingSubscribed_ && !bindingRevision_) {
    if (now_ - linkPhaseAt_ >= kBindingTimeoutMs) {
      disconnect("BINDING_TIMEOUT");
      return;
    }
    if (now_ - lastBindingRequestAt_ >= kBindingRetryMs) askForBinding();
  }
  if (bindingRevision_ && now_ - linkPhaseAt_ >= kSubscriptionTimeoutMs) {
    if (!robotSubscriptionsReady()) {
      disconnect("ROBOT_SUBACK_TIMEOUT");
      return;
    }
    if (!online_) {
      disconnect("PRESENCE_TIMEOUT");
      return;
    }
  }
  if (connected_ && !benchEnabled() && !manualFloorSubscribed_ && manualFloorSub_ < 0 &&
      now_ - manualFloorSubscribeAt_ >= kManualFloorSubRetryMs) subscribeManualFloor();
  if (!transportFault_) updateOnline();
  if (online_ && !transportFault_) {
    if (benchEnabled()) serviceBench();
    else if (manualFloorRunning()) serviceManualFloor();
    else serviceTrips();
    reportState();
  }
  if (transportFault_) disconnect(transportFault_);
}

LiftController::Diagnostics LiftController::diagnostics(bool networkReady, bool clockReady) const {
  Diagnostics result;
  result.error = mqtt_.diagnosticError();
  result.bindingRevision = bindingRevision_;
  result.lastStateMs = lastStateAt_;
  result.connectionAttempts = connectionAttempts_;
  result.disconnects = disconnects_;
  result.lastDisconnectReason = lastDisconnectReason_;
  result.lastBrokerAckMs = lastBrokerAckAt_;
  if (connectionAttempts_ && !hasClient_) {
    const int32_t delay = static_cast<int32_t>(reconnectAt_ - now_);
    if (delay > 0) result.reconnectDelayMs = delay;
  }
  result.connected = connected_;
  result.bindingSubscribed = bindingSubscribed_;
  result.online = online_;
  result.bench = benchEnabled();

  if (!networkReady) result.phase = "WAITING_NETWORK";
  else if (!clockReady) result.phase = "WAITING_TIME";
  else if (!settingsOk_) result.phase = "INVALID_SETTINGS";
  else if (!hasClient_) result.phase = "RETRYING";
  else if (!connected_) result.phase = "CONNECTING";
  else if (!bindingSubscribed_) result.phase = "WAITING_SUBACK";
  else if (!bindingRevision_) result.phase = "WAITING_BINDING";
  else if (online_) result.phase = "ONLINE";
  else {
    result.phase = "PUBLISHING";
    for (const Robot &robot : robots_) {
      if (robot.id[0] && !robot.subscribed) {
        result.phase = "WAITING_ROBOT_SUBSCRIPTIONS";
        break;
      }
    }
  }
  return result;
}

bool LiftController::prepareFirmwareUpdate(uint32_t now) {
  if (!persistenceOk_ || benchArmed() || panel_.benchPulseActive() ||
      manualFloorRunning() || hasUnfinishedTrip()) return false;
  if (config_.outputsEnabled) {
    const LiftFeedback feedback = panel_.feedback();
    if (!feedback.valid || !feedback.configured ||
        !feedback.stopped || !feedback.doorClosed || !feedback.thresholdClear || !feedback.cabinClear) {
      return false;
    }
  }

  panel_.release();
  if (!panel_.allOutputsOff()) return false;
  now_ = now;
  if (hasClient_) disconnect("OTA_MAINTENANCE");
  return true;
}

void LiftController::startLink() {
  ++connectionAttempts_;
  connectStartedAt_ = now_;
  newUuid(session_);
  cJSON *will = message("PRESENCE");
  if (!will) {
    lastDisconnectReason_ = "WILL_ALLOCATION_FAILED";
    scheduleReconnect();
    return;
  }
  cJSON_AddBoolToObject(will, "online", false);
  const bool willReady = cJSON_PrintPreallocated(will, will_, sizeof(will_), false);
  cJSON_Delete(will);
  char topic[256];
  snprintf(topic, sizeof(topic), "%s/presence", base_);
  hasClient_ = willReady && mqtt_.start(config_.brokerUri, config_.moduleId, config_.brokerUser,
                                      config_.brokerPassword, config_.brokerCaPem, topic, will_);
  if (!hasClient_) {
    lastDisconnectReason_ = "MQTT_START_FAILED";
    scheduleReconnect();
    log_.println("ERR MQTT start");
  }
}

void LiftController::scheduleReconnect() {
  reconnectAt_ = millis() + retryDelayMs_;
  retryDelayMs_ = min(retryDelayMs_ * 2, kMaxRetryMs);
}

void LiftController::disconnect(const char *reason) {
  ++disconnects_;
  lastDisconnectReason_ = reason;
  disableBenchOutputs();
  if (manualFloorRunning()) stopManualFloor(ManualFloorResult::Aborted);
  panel_.release();
  abortActive(Reason::ControllerFault);
  mqtt_.stop();
  hasClient_ = connected_ = online_ = bindingSubscribed_ = false;
  transportFault_ = nullptr;
  lastBrokerAckAt_ = 0;
  bindingSub_ = -1;
  benchSub_ = -1;
  benchSubscribed_ = false;
  manualFloorSub_ = -1;
  manualFloorSubscribed_ = false;
  lastManualFloorCommandAt_ = 0;
  benchAckId_[0] = '\0';
  benchResult_ = BenchResult::None;
  lastBenchCommandAt_ = lastBenchStopAt_ = 0;
  bindingRequestId_[0] = '\0';
  bindingRevision_ = stateSeq_ = 0;
  lastStateSignature_ = UINT32_MAX;
  memset(robots_, 0, sizeof(robots_));
  scheduleReconnect();
  log_.print("MQTT offline: ");
  log_.println(reason);
}

void LiftController::handleEvent() {
  switch (event_.kind) {
    case MqttLink::Kind::Connected: {
      char topic[256];
      snprintf(topic, sizeof(topic), "%s/%s", base_, kBindingTopic);
      bindingSub_ = mqtt_.subscribe(topic);
      if (benchEnabled()) {
        snprintf(topic, sizeof(topic), "%s/%s", base_, kBenchPulseTopic);
        benchSub_ = mqtt_.subscribe(topic);
      } else subscribeManualFloor();
      connected_ = true;
      linkPhaseAt_ = now_;
      if (bindingSub_ < 0) transportFault_ = "BINDING_SUBSCRIBE_FAILED";
      break;
    }
    case MqttLink::Kind::SubscribeAck:
      if (benchSub_ >= 0 && event_.id == benchSub_) {
        benchSubscribed_ = event_.accepted;
        if (!benchSubscribed_) log_.println("Bench test subscription unavailable.");
      } else if (manualFloorSub_ >= 0 && event_.id == manualFloorSub_) {
        manualFloorSub_ = -1;
        manualFloorSubscribed_ = event_.accepted;
        lastStateSignature_ = UINT32_MAX;
      } else if (!event_.accepted) {
        transportFault_ = "SUBSCRIPTION_REJECTED";
      } else if (event_.id == bindingSub_) {
        bindingSubscribed_ = true;
        linkPhaseAt_ = now_;
        askForBinding();
      } else {
        for (Robot &robot : robots_) {
          if (robot.id[0] && robot.subId == event_.id) robot.subscribed = true;
        }
      }
      break;
    case MqttLink::Kind::Data:
      if (!event_.retained) handleData(event_.topic, event_.payload, event_.qosOne);
      break;
    case MqttLink::Kind::Disconnected:
      transportFault_ = "MQTT_DISCONNECTED";
      break;
    case MqttLink::Kind::Fault:
      transportFault_ = "MQTT_TRANSPORT_FAULT";
      break;
    case MqttLink::Kind::UnsubscribeAck:
      break;
  }
}

bool LiftController::benchEnabled() const {
  return config_.benchTestsEnabled && !config_.outputsEnabled;
}

bool LiftController::benchArmed() const {
  return benchWindowId_[0] != '\0';
}

void LiftController::disableBenchOutputs() {
  if (!benchEnabled()) return;
  benchWindowId_[0] = '\0';
  panel_.stopBenchPulse();
  if (benchResult_ == BenchResult::Pending || benchResult_ == BenchResult::Pulsing) {
    benchResult_ = BenchResult::Rejected;
  }
}

void LiftController::serviceBench() {
  if (benchArmed() && !panel_.healthy()) disableBenchOutputs();
  if (benchResult_ == BenchResult::Pulsing && benchChannel_ < 24) {
    if (!panel_.benchPulseActive()) {
      benchResult_ = BenchResult::Rejected;
    } else if (benchAtTarget()) {
      panel_.stopBenchPulse();
      benchResult_ = panel_.healthy() ? BenchResult::Done : BenchResult::Rejected;
    } else {
      panel_.renewBenchFloor(now_);
    }
    return;
  }
  if (benchResult_ == BenchResult::Pending && panel_.outputActive(benchChannel_)) {
    benchResult_ = BenchResult::Pulsing;
  }
  if ((benchResult_ == BenchResult::Pending || benchResult_ == BenchResult::Pulsing) &&
      !panel_.benchPulseActive()) {
    benchResult_ = panel_.benchPulseCompleted() ? BenchResult::Done : BenchResult::Rejected;
  }
}

bool LiftController::benchAtTarget() const {
  // The bench has no cabin-stopped contact; use the same fresh RFID confirmation.
  return rfidConfirmsFloor(benchChannel_);
}

void LiftController::handleBenchPulse(const cJSON *data) {
  const cJSON *version = field(data, "v");
  const char *type = string(data, "type");
  const char *messageId = string(data, "msgId");
  const int64_t timestamp = parseTime(string(data, "ts"));
  if (!benchEnabled() || !benchSubscribed_ || !cJSON_IsNumber(version) || version->valuedouble != 1 ||
      !same(string(data, "moduleId"), config_.moduleId) ||
      !same(string(data, "controllerSessionId"), session_) || same(messageId, benchAckId_) ||
      timestamp <= lastBenchStopAt_ || !fresh(timestamp, utcMs(), 7000)) return;

  const bool disable = same(type, "BENCH_DISABLE");
  if (disable || same(type, "BENCH_STOP")) {
    if (timestamp < lastBenchCommandAt_) return;
    lastBenchStopAt_ = timestamp;
    if (disable) disableBenchOutputs();
    else panel_.stopBenchPulse();
    benchResult_ = panel_.healthy() ? BenchResult::Stopped : BenchResult::Rejected;
    copy(benchAckId_, messageId);
    lastStateSignature_ = UINT32_MAX;
    return;
  }

  if (timestamp <= lastBenchCommandAt_ || panel_.benchPulseActive()) return;
  if (same(type, "BENCH_TIMING")) {
    const cJSON *on = field(data, "onMs");
    const cJSON *off = field(data, "offMs");
    const bool numeric = cJSON_IsNumber(on) && cJSON_IsNumber(off) && on->valueint > 0 && off->valueint > 0 &&
                         on->valuedouble == on->valueint && off->valuedouble == off->valueint;
    lastBenchCommandAt_ = timestamp;
    benchResult_ = timing_ && numeric && timing_->saveDurations(on->valueint, off->valueint)
                     ? BenchResult::TimingSaved : BenchResult::Rejected;
    copy(benchAckId_, messageId);
    lastStateSignature_ = UINT32_MAX;
    return;
  }

  if (same(type, "BENCH_ENABLE")) {
    lastBenchCommandAt_ = timestamp;
    if (panel_.healthy() && panel_.feedback().valid) {
      if (!benchArmed()) newUuid(benchWindowId_);
      benchResult_ = BenchResult::Enabled;
    } else {
      disableBenchOutputs();
      benchResult_ = BenchResult::Rejected;
    }
    copy(benchAckId_, messageId);
    lastStateSignature_ = UINT32_MAX;
    return;
  }

  const cJSON *channel = field(data, "channel");
  if (!same(type, "BENCH_PULSE") ||
      !cJSON_IsNumber(channel) || channel->valueint < 1 || channel->valueint > 24 ||
      channel->valuedouble != channel->valueint) return;

  const bool allowed = benchArmed() && same(string(data, "benchWindowId"), benchWindowId_);
  if (allowed) lastBenchCommandAt_ = timestamp;
  copy(benchAckId_, messageId);
  benchChannel_ = static_cast<uint8_t>(channel->valueint);
  benchResult_ = BenchResult::Rejected;
  if (allowed) {
    if (benchChannel_ == 24) {
      if (panel_.startBenchPulse(benchChannel_, now_)) benchResult_ = BenchResult::Pending;
    } else if (benchAtTarget()) {
      benchResult_ = BenchResult::Done;
    } else if (panel_.startBenchFloor(benchChannel_, now_)) {
      benchResult_ = BenchResult::Pulsing;
    }
  }
  lastStateSignature_ = UINT32_MAX;
}

void LiftController::subscribeManualFloor() {
  char topic[256];
  snprintf(topic, sizeof(topic), "%s/%s", base_, kManualFloorTopic);
  manualFloorSubscribeAt_ = now_;
  manualFloorSub_ = mqtt_.subscribe(topic);
}

void LiftController::handleManualFloor(const cJSON *data) {
  const cJSON *version = field(data, "v");
  const char *type = string(data, "type");
  const char *commandId = string(data, "msgId");
  const int64_t timestamp = parseTime(string(data, "ts"));
  if (!manualFloorSubscribed_ || !cJSON_IsNumber(version) || version->valuedouble != 1 ||
      !same(string(data, "moduleId"), config_.moduleId) || !same(string(data, "controllerSessionId"), session_) ||
      !fresh(timestamp, utcMs(), kManualFloorLeaseMs)) return;

  if (same(type, "MANUAL_FLOOR_CANCEL")) {
    if (manualFloorRunning() && same(string(data, "targetCommandId"), manualFloorCommandId_)) {
      if (timestamp > lastManualFloorCommandAt_) lastManualFloorCommandAt_ = timestamp;
      stopManualFloor(ManualFloorResult::Canceled);
    }
    return;
  }

  const bool configuringTiming = same(type, "MANUAL_FLOOR_TIMING");
  if (!configuringTiming && !same(type, "MANUAL_FLOOR")) return;
  if (same(commandId, manualFloorCommandId_)) {
    lastStateSignature_ = UINT32_MAX;
    return;
  }
  if (timestamp <= lastManualFloorCommandAt_) return;
  lastManualFloorCommandAt_ = timestamp;
  // Do not replace an active call or let a duplicate competing command start later.
  if (manualFloorRunning()) return;

  copy(manualFloorCommandId_, commandId);
  manualFloorTarget_ = configuringTiming ? 0 : floorNumber(data, "floor");
  manualFloorResult_ = ManualFloorResult::Rejected;
  lastStateSignature_ = UINT32_MAX;

  if (hasUnfinishedTrip() || !panel_.allOutputsOff()) return;
  if (configuringTiming) {
    const cJSON *on = field(data, "onMs");
    const cJSON *off = field(data, "offMs");
    if (timing_ && cJSON_IsNumber(on) && cJSON_IsNumber(off) && on->valueint > 0 && off->valueint > 0 &&
        on->valuedouble == on->valueint && off->valuedouble == off->valueint &&
        timing_->saveDurations(on->valueint, off->valueint)) manualFloorResult_ = ManualFloorResult::TimingSaved;
    return;
  }

  const LiftFeedback feedback = panel_.feedback();
  if (!manualFloorTarget_ || !manualFloorReady(feedback)) return;
  if (panel_.manualFloorButtonsEnabled()) {
    startNativeFloorCall(commandId, manualFloorTarget_);
    return;
  }
  if (feedback.stopped && rfidConfirmsFloor(manualFloorTarget_)) {
    manualFloorResult_ = ManualFloorResult::Arrived;
  } else if (feedback.doorClosed) {
    manualFloorStartedAt_ = now_;
    manualFloorResult_ = ManualFloorResult::Running;
  }
}

void LiftController::startNativeFloorCall(const char *commandId, uint8_t floor) {
  copy(manualFloorCommandId_, commandId);
  manualFloorTarget_ = floor;
  manualFloorStartedAt_ = now_;
  manualFloorResult_ = panel_.pressManualFloorButton(floor, timing_->onMs())
                           ? ManualFloorResult::Running : ManualFloorResult::Rejected;
  lastStateSignature_ = UINT32_MAX;
}

bool LiftController::manualFloorRunning() const {
  return manualFloorResult_ == ManualFloorResult::Running;
}

LiftController::ManualFloorResult LiftController::pollNativeFloorCall(uint8_t floor) {
  if (panel_.outputActive(floor)) return ManualFloorResult::Running;
  if (floorStable_ && rfidConfirmsFloor(floor)) {
    return panel_.allOutputsOff() ? ManualFloorResult::Pressed : ManualFloorResult::Aborted;
  }
  if (panel_.manualFloorButtonReady() &&
      (!panel_.allOutputsOff() || !panel_.pressManualFloorButton(floor, timing_->onMs()))) {
    return ManualFloorResult::Aborted;
  }
  return ManualFloorResult::Running;
}

bool LiftController::manualFloorReady(const LiftFeedback &feedback) const {
  const uint32_t ackAt = lastBrokerAckAt_ ? lastBrokerAckAt_ : onlineAt_;
  if (now_ - ackAt >= kManualFloorLeaseMs) return false;
  if (panel_.manualFloorButtonsEnabled()) {
    return timing_ && persistenceOk_ && !transportFault_ && panel_.healthy();
  }
  return ready() &&
         feedback.valid && feedback.configured && feedback.permit && feedback.thresholdClear && feedback.cabinClear;
}

bool LiftController::floorCallsAvailable(const LiftFeedback &feedback) const {
  if (!panel_.manualFloorButtonsEnabled()) return ready();
  if (!manualFloorReady(feedback)) return false;
  for (const Trip &trip : journal_.trips) if (trip.stage == Stage::Recovery) return false;
  return true;
}

bool LiftController::isNativePickup(const Trip &trip) const {
  return panel_.manualFloorButtonsEnabled() && trip.stage == Stage::Calling && !trip.dropoff &&
         !trip.grantId[0] && !trip.acceptedGrant[0];
}

LiftController::RobotPickupStatus LiftController::robotPickupStatus(const LiftFeedback &feedback) const {
  if (!persistenceOk_ || !panel_.healthy()) return RobotPickupStatus::Error;
  if (!floorCallsAvailable(feedback)) return RobotPickupStatus::NotReady;
  if (manualFloorRunning() || hasUnfinishedTrip() || !panel_.manualFloorButtonReady()) {
    return RobotPickupStatus::Busy;
  }
  return RobotPickupStatus::Ready;
}

bool LiftController::hasUnfinishedTrip() const {
  for (const Trip &trip : journal_.trips) {
    if (trip.stage != Stage::Unused && !finished(trip.stage)) return true;
  }
  return false;
}

void LiftController::serviceManualFloor() {
  const LiftFeedback feedback = panel_.feedback();
  if (!manualFloorReady(feedback) || hasUnfinishedTrip()) {
    stopManualFloor(ManualFloorResult::Aborted);
    return;
  }
  if (panel_.manualFloorButtonsEnabled()) {
    if (now_ - manualFloorStartedAt_ >= config_.arrivalTimeoutMs) {
      stopManualFloor(ManualFloorResult::Timeout);
      return;
    }
    const ManualFloorResult result = pollNativeFloorCall(manualFloorTarget_);
    if (result != ManualFloorResult::Running) stopManualFloor(result);
    return;
  }
  const bool inTargetZone = rfidConfirmsFloor(manualFloorTarget_);
  if (inTargetZone && feedback.stopped) {
    stopManualFloor(ManualFloorResult::Arrived);
  } else if (now_ - manualFloorStartedAt_ >= config_.arrivalTimeoutMs) {
    stopManualFloor(ManualFloorResult::Timeout);
  } else if (!feedback.doorClosed) {
    stopManualFloor(ManualFloorResult::Aborted);
  } else if (inTargetZone) {
    // Stop pulsing immediately in the target zone while waiting for the stopped contact.
    panel_.release();
  } else {
    panel_.request(manualFloorTarget_, false, LiftPanel::FloorRequest::Manual);
  }
}

void LiftController::stopManualFloor(ManualFloorResult result) {
  panel_.release();
  manualFloorResult_ = panel_.healthy() ? result : ManualFloorResult::Aborted;
  lastStateSignature_ = UINT32_MAX;
}

cJSON *LiftController::message(const char *type, const char *robotId, const char *robotSession) const {
  cJSON *data = cJSON_CreateObject();
  if (!data) return nullptr;
  char id[37], ts[25];
  newUuid(id);
  formatTime(utcMs(), ts);
  cJSON_AddNumberToObject(data, "v", 1);
  cJSON_AddStringToObject(data, "type", type);
  cJSON_AddStringToObject(data, "msgId", id);
  cJSON_AddStringToObject(data, "ts", ts);
  cJSON_AddStringToObject(data, "storeId", config_.storeId);
  cJSON_AddStringToObject(data, "elevatorId", config_.elevatorId);
  cJSON_AddStringToObject(data, "controllerSessionId", session_);
  if (robotId) cJSON_AddStringToObject(data, "robotId", robotId);
  if (robotSession) cJSON_AddStringToObject(data, "robotSessionId", robotSession);
  return data;
}

bool LiftController::publish(const char *suffix, cJSON *data, bool retain) {
  if (!data) return false;
  char topic[280];
  snprintf(topic, sizeof(topic), "%s/%s", base_, suffix);
  char *payload = cJSON_PrintUnformatted(data);
  const bool sent = payload && mqtt_.publish(topic, payload, retain);
  cJSON_free(payload);
  cJSON_Delete(data);
  if (!sent) transportFault_ = "PUBLISH_FAILED";
  return sent;
}

void LiftController::askForBinding() {
  lastBindingRequestAt_ = now_;
  cJSON *data = message("BINDING_REQUEST");
  if (!data) return;
  copy(bindingRequestId_, string(data, "msgId"));
  cJSON_AddStringToObject(data, "moduleId", config_.moduleId);
  bindingRequestedAt_ = now_;
  publish(kBindingRequestTopic, data);
}

void LiftController::applyBinding(const cJSON *data) {
  if (!same(string(data, "type"), "BINDINGS") || !same(string(data, "moduleId"), config_.moduleId) ||
      !same(string(data, "controllerSessionId"), session_) ||
      !fresh(parseTime(string(data, "ts")), utcMs(), kMessageAgeMs)) return;
  const cJSON *revision = field(data, "bindingRev");
  const cJSON *list = field(data, "robotIds");
  if (!cJSON_IsNumber(revision) || revision->valuedouble < 1 || revision->valuedouble > UINT32_MAX ||
      !cJSON_IsArray(list) || cJSON_GetArraySize(list) > static_cast<int>(kRobotLimit)) return;
  const auto rev = static_cast<uint32_t>(revision->valuedouble);
  if (rev != revision->valuedouble || rev < bindingRevision_) return;
  if (!bindingRevision_ && (!bindingRequestId_[0] || !same(string(data, "replyTo"), bindingRequestId_) ||
                           now_ - bindingRequestedAt_ > kMessageAgeMs)) return;

  Robot updated[kRobotLimit]{};
  size_t count = 0;
  for (const cJSON *item = list->child; item; item = item->next) {
    const char *id = cJSON_GetStringValue(item);
    if (!identifier(id)) return;
    for (size_t i = 0; i < count; ++i) if (same(updated[i].id, id)) return;
    if (const Robot *prior = findRobot(id)) updated[count] = *prior;
    else copy(updated[count].id, id);
    ++count;
  }
  if (rev == bindingRevision_) return;
  for (const Robot &old : robots_) {
    if (!old.id[0]) continue;
    bool kept = false;
    for (size_t i = 0; i < count; ++i) kept |= same(old.id, updated[i].id);
    if (kept) continue;
    for (Trip &trip : journal_.trips) {
      if (trip.stage == Stage::Unused || finished(trip.stage) || !same(trip.robotId, old.id)) continue;
      if (trip.stage == Stage::Queued) changeStage(trip, Stage::Skipped, Reason::BindingRevoked);
      else {
        panel_.release();
        changeStage(trip, isNativePickup(trip) ? Stage::Skipped : Stage::Recovery, Reason::BindingRevoked);
      }
    }
    char suffix[80], topic[280];
    robotTopic(suffix, old.id, "up");
    snprintf(topic, sizeof(topic), "%s/%s", base_, suffix);
    if (mqtt_.unsubscribe(topic) < 0) transportFault_ = "ROBOT_UNSUBSCRIBE_FAILED";
  }
  memcpy(robots_, updated, sizeof(robots_));
  if (!bindingRevision_) for (uint32_t &since : queuedSince_) since = now_;
  bindingRevision_ = rev;
  linkPhaseAt_ = now_;
  bindingRequestId_[0] = '\0';
  for (Robot &robot : robots_) {
    if (!robot.id[0] || robot.subId > 0) continue;
    char suffix[80], topic[280];
    robotTopic(suffix, robot.id, "up");
    snprintf(topic, sizeof(topic), "%s/%s", base_, suffix);
    robot.subId = mqtt_.subscribe(topic);
    if (robot.subId < 0) transportFault_ = "ROBOT_SUBSCRIBE_FAILED";
  }
}

bool LiftController::robotSubscriptionsReady() const {
  for (const Robot &robot : robots_) if (robot.id[0] && !robot.subscribed) return false;
  return true;
}

bool LiftController::brokerAlive() {
  const uint32_t current = mqtt_.publishedAcks();
  if (current != publishedAcks_) {
    publishedAcks_ = current;
    lastBrokerAckAt_ = now_;
    if (now_ - onlineAt_ >= kStableSessionMs) retryDelayMs_ = kInitialRetryMs;
  }
  const uint32_t since = lastBrokerAckAt_ ? lastBrokerAckAt_ : onlineAt_;
  return now_ - since < kBrokerAckTimeoutMs;
}

void LiftController::updateOnline() {
  if (!connected_ || !bindingRevision_ || online_ || !robotSubscriptionsReady()) return;
  cJSON *data = message("PRESENCE");
  if (!data) return;
  cJSON_AddBoolToObject(data, "online", true);
  publishedAcks_ = mqtt_.publishedAcks();
  online_ = publish("presence", data, true);
  if (online_) {
    onlineAt_ = now_;
    log_.println("MQTT online; binding accepted");
  }
}

void LiftController::handleData(const char *topic, const char *payload, bool qosOne) {
  const size_t prefix = strlen(base_);
  if (strncmp(topic, base_, prefix) != 0 || topic[prefix] != '/') return;
  const char *suffix = topic + prefix + 1;
  if (!boundedJson(payload)) return;
  cJSON *data = cJSON_ParseWithOpts(payload, nullptr, true);
  if (!data) return;
  if (objectWithUniqueKeys(data) && same(string(data, "storeId"), config_.storeId) &&
      same(string(data, "elevatorId"), config_.elevatorId) && uuid(string(data, "msgId"))) {
    const cJSON *version = field(data, "v");
    if (same(suffix, kBindingTopic) && bindingSubscribed_) {
      if (cJSON_IsNumber(version) && version->valuedouble == 1) applyBinding(data);
    } else if (online_ && benchEnabled() && same(suffix, kBenchPulseTopic)) {
      handleBenchPulse(data);
    } else if (same(suffix, kManualFloorTopic)) {
      if (online_ && qosOne && !benchEnabled()) handleManualFloor(data);
    } else if (online_ && !benchEnabled()) {
      if (Robot *robot = findRobot(string(data, "robotId")); robot && robot->subscribed) {
        char expected[80];
        robotTopic(expected, robot->id, "up");
        if (same(suffix, expected)) handleRobot(*robot, data, payload);
      }
    }
  }
  cJSON_Delete(data);
}

void LiftController::handleRobot(Robot &robot, const cJSON *data, const char *payload) {
  const char *robotSession = string(data, "robotSessionId");
  const char *msgId = string(data, "msgId");
  const char *type = string(data, "type");
  if (!uuid(robotSession)) return;
  Robot reply = robot;
  copy(reply.session, robotSession);
  const cJSON *version = field(data, "v");
  if (!cJSON_IsNumber(version) || version->valuedouble != 1) {
    sendAck(reply, msgId, Result::UnsupportedVersion);
    return;
  }
  const bool sync = same(type, "SYNC");
  const bool ping = same(type, "PING");
  if (!sync && (!same(robot.session, robotSession) || !same(string(data, "controllerSessionId"), session_))) {
    if (!ping) sendAck(reply, msgId, Result::NotSynced);
    return;
  }
  const int64_t utc = utcMs();
  const int64_t timestamp = parseTime(string(data, "ts"));
  if (ping) {
    if (fresh(timestamp, utc, kPingTimeoutMs) && timestamp > robot.pingAt && timestamp >= robot.syncAt) {
      robot.pingAt = timestamp;
      robot.lastPingMs = now_;
    }
    return;
  }
  uint8_t digest[32];
  size_t digestLen = 0;
  if (psa_hash_compute(PSA_ALG_SHA_256, reinterpret_cast<const uint8_t *>(payload), strlen(payload),
                       digest, sizeof(digest), &digestLen) != PSA_SUCCESS || digestLen != sizeof(digest)) return;
  AckRecord *newRecord = nullptr;
  for (AckRecord &record : journal_.acks) {
    const Trip *associated = record.snapshot.requestId[0] ? findTrip(record.robotId, record.snapshot.requestId) : nullptr;
    const int64_t expiryStart = associated ? associated->completedAt : record.acceptedAt;
    if (!record.msgId[0] || (expiryStart > 0 && utc - expiryStart >= kHistoryMs)) {
      if (!newRecord) newRecord = &record;
      continue;
    }
    if (!same(record.robotId, robot.id) || !same(record.msgId, msgId)) continue;
    if (memcmp(record.digest, digest, sizeof(digest)) != 0) {
      sendAck(reply, msgId, Result::IdConflict);
    } else if (!same(record.controllerSession, session_) || !same(robot.session, robotSession)) {
      sendAck(reply, msgId, Result::NotSynced);
    } else {
      sendAck(reply, msgId, record.result, record.snapshot.stage == Stage::Unused ? nullptr : &record.snapshot, &record);
    }
    return;
  }
  if (!fresh(timestamp, utc, kMessageAgeMs)) {
    sendAck(reply, msgId, timestamp ? Result::Expired : Result::BadPayload);
    return;
  }
  if (!newRecord || !persistenceOk_) {
    sendAck(reply, msgId, Result::NotReady);
    return;
  }

  const char *requestId = string(data, "requestId");
  Trip *trip = nullptr;
  bool changed = false;
  Result result = Result::BadPayload;
  if (sync) {
    const cJSON *requestField = field(data, "requestId");
    if (cJSON_IsNull(requestField) || uuid(requestId)) {
      if (robot.session[0] && timestamp <= robot.syncAt) {
        sendAck(reply, msgId, Result::Expired);
        return;
      }
      Trip *active = activeTrip();
      if (!same(robot.session, robotSession)) {
        int retiredSlot = -1;
        for (size_t i = 0; i < sizeof(robot.retiredUntil) / sizeof(robot.retiredUntil[0]); ++i) {
          if (robot.retiredUntil[i] <= utc) retiredSlot = i;
          else if (same(robot.retiredSessions[i], robotSession)) {
            sendAck(reply, msgId, Result::NotSynced);
            return;
          }
        }
        if (robot.session[0]) {
          if (retiredSlot < 0) {
            sendAck(reply, msgId, Result::NotReady);
            return;
          }
          copy(robot.retiredSessions[retiredSlot], robot.session);
          robot.retiredUntil[retiredSlot] = INT64_MAX;
          if (active && same(active->robotId, robot.id)) {
            panel_.release();
            setStage(*active, Stage::Recovery, Reason::PositionUncertain);
          }
        }
        robot.pingAt = 0;
        robot.lastPingMs = 0;
      }
      copy(robot.session, robotSession);
      robot.syncAt = timestamp;
      if (requestId) {
        trip = findTrip(robot.id, requestId);
      } else {
        for (Trip &candidate : journal_.trips) {
          if (candidate.stage == Stage::Unused || finished(candidate.stage) || !same(candidate.robotId, robot.id)) continue;
          trip = &candidate;
          break;
        }
      }
      result = Result::Ok;
    }
  } else if (same(type, "CALL") && uuid(requestId) && same(string(data, "status"), "WAITING")) {
    const uint8_t pickup = floorNumber(data, "pickupFloor");
    const uint8_t destination = floorNumber(data, "destinationFloor");
    Trip *previous = findTrip(robot.id, requestId);
    const AckRecord *previousPickup = findLegacyPickupRequest(robot.id, requestId, utc);
    if (!pickup || !destination || pickup == destination) {
      result = Result::InvalidFloor;
    } else if (previous) {
      result = (previous->pickup == pickup && previous->destination == destination) ? Result::Ok : Result::IdConflict;
      if (result == Result::Ok) trip = previous;
    } else if (previousPickup) {
      const Trip &previousRequest = previousPickup->snapshot;
      result = previousRequest.pickup == pickup && previousRequest.destination == destination
                   ? Result::Expired : Result::IdConflict;
    } else if (manualFloorRunning()) {
      result = Result::RobotBusy;
    } else if (!floorCallsAvailable(panel_.feedback())) {
      result = Result::NotReady;
    } else {
      Trip *slot = nullptr;
      result = Result::NotReady;
      for (Trip &candidate : journal_.trips) {
        if (candidate.stage != Stage::Unused && !finished(candidate.stage) && same(candidate.robotId, robot.id)) {
          result = Result::RobotBusy;
          break;
        }
        if (!slot && (candidate.stage == Stage::Unused ||
                      (finished(candidate.stage) && utc - candidate.completedAt >= kHistoryMs))) slot = &candidate;
      }
      if (slot && result != Result::RobotBusy) {
        trip = slot;
        *trip = {};
        copy(trip->robotId, robot.id);
        copy(trip->requestId, requestId);
        newUuid(trip->tripId);
        trip->createdAt = utc;
        trip->order = ++journal_.nextOrder;
        trip->pickup = pickup;
        trip->destination = destination;
        setStage(*trip, Stage::Queued);
        changed = true;
        result = Result::Ok;
      }
    }
  } else if (same(type, "ROBOT_STATUS") && uuid(requestId) && uuid(string(data, "tripId"))) {
    Trip *matched = findTrip(robot.id, requestId);
    if (!matched || !same(matched->tripId, string(data, "tripId"))) {
      result = Result::UnknownTrip;
    } else {
      result = handleStatus(data, *matched, robot, changed);
      if (result == Result::Ok) trip = matched;
    }
  }
  durableAck(*newRecord, reply, msgId, digest, result, trip, changed);
}

const LiftController::AckRecord *LiftController::findLegacyPickupRequest(const char *robotId, const char *requestId,
                                                                         int64_t utc) const {
  for (const AckRecord &record : journal_.acks) {
    if (record.msgId[0] && record.result == Result::LegacyPickupOnly && utc - record.acceptedAt < kHistoryMs &&
        same(record.robotId, robotId) && same(record.snapshot.requestId, requestId)) {
      return &record;
    }
  }
  return nullptr;
}

void LiftController::durableAck(AckRecord &record, const Robot &robot, const char *msgId, const uint8_t *digest,
                                Result result, const Trip *trip, bool changed) {
  record = {};
  copy(record.msgId, msgId);
  newUuid(record.ackId);
  copy(record.robotId, robot.id);
  copy(record.controllerSession, session_);
  memcpy(record.digest, digest, sizeof(record.digest));
  record.result = result;
  record.acceptedAt = utcMs();
  if (trip) record.snapshot = *trip;
  if (persist()) {
    if (changed && trip && trip->stage == Stage::Queued) reportState();
    sendAck(robot, msgId, result, trip, &record);
    if (changed && trip) reportTrip(*trip);
  } else {
    sendAck(robot, msgId, Result::NotReady);
  }
}

LiftController::Result LiftController::handleStatus(const cJSON *data, Trip &trip, const Robot &robot, bool &changed) {
  const char *status = string(data, "status");
  const char *grant = string(data, "grantId");
  if ((!uuid(grant) && !cJSON_IsNull(field(data, "grantId"))) || !string(data, "phase") || !status) return Result::BadPayload;
  if (&trip != activeTrip() || !same(phase(trip), string(data, "phase"))) return Result::OutOfOrder;
  const LiftFeedback feedback = panel_.feedback();
  if (!linked(&robot)) return Result::Unsafe;
  if (trip.stage == Stage::Recovery && !trip.crossingConfirmed && same(trip.acceptedGrant, grant) &&
      same(status, trip.dropoff ? "EXITED" : "ENTERED")) {
    if (!arrival(trip, feedback) || !feedback.thresholdClear || feedback.cabinClear != trip.dropoff) return Result::Unsafe;
    trip.crossingConfirmed = true;
    ++trip.rev;
    changed = true;
    return Result::Ok;
  }
  if (same(status, "CANNOT_ENTER") && !trip.dropoff) {
    const char *reason = string(data, "reason");
    if (!same(reason, "BLOCKED") && !same(reason, "ROBOT_FAULT") && !same(reason, "TIMEOUT")) return Result::BadPayload;
    if (trip.stage != Stage::Calling && trip.stage != Stage::Arrived && trip.stage != Stage::DoorOpened && trip.stage != Stage::Entering) {
      return Result::OutOfOrder;
    }
    if (trip.grantId[0] ? !same(trip.grantId, grant) : grant != nullptr) return Result::OutOfOrder;
    panel_.release();
    const bool clear = isNativePickup(trip) ||
                       (feedback.valid && feedback.permit && feedback.thresholdClear && feedback.cabinClear);
    setStage(trip, clear ? Stage::Skipped : Stage::Recovery, Reason::CannotEnter);
  } else {
    if (!same(grant, trip.grantId)) return Result::OutOfOrder;
    const bool starting = same(status, trip.dropoff ? "EXITING" : "ENTERING");
    if (starting && trip.stage == Stage::DoorOpened) {
      if (utcMs() >= trip.grantUntil) return Result::GrantExpired;
      if (!arrival(trip, feedback) || !feedback.doorOpen || !feedback.thresholdClear || !panel_.outputActive(24)) {
        return Result::Unsafe;
      }
      copy(trip.acceptedGrant, trip.grantId);
      setStage(trip, trip.dropoff ? Stage::Exiting : Stage::Entering);
    } else if (same(status, trip.dropoff ? "EXITED" : "ENTERED") &&
               trip.stage == (trip.dropoff ? Stage::Exiting : Stage::Entering)) {
      if (!arrival(trip, feedback)) return Result::Unsafe;
      trip.crossingConfirmed = true;
      setStage(trip, trip.dropoff ? Stage::Exited : Stage::Entered);
    } else {
      return Result::OutOfOrder;
    }
  }
  changed = true;
  return Result::Ok;
}

void LiftController::sendAck(const Robot &robot, const char *replyTo, Result result, const Trip *trip, const AckRecord *saved) {
  static const char *const codes[] = {
    nullptr, "BAD_PAYLOAD", "UNSUPPORTED_VERSION", "EXPIRED", "NOT_BOUND", "NOT_SYNCED", "INVALID_FLOOR", "NOT_READY",
    "ROBOT_BUSY", "UNKNOWN_TRIP", "OUT_OF_ORDER", "GRANT_EXPIRED", "UNSAFE", "ID_CONFLICT", "EXPIRED"
  };
  cJSON *data = message("ACK", robot.id, robot.session);
  if (!data) return;
  if (saved) {
    char ts[25];
    formatTime(saved->acceptedAt, ts);
    cJSON_SetValuestring(cJSON_GetObjectItemCaseSensitive(data, "msgId"), saved->ackId);
    cJSON_SetValuestring(cJSON_GetObjectItemCaseSensitive(data, "ts"), ts);
  }
  cJSON_AddStringToObject(data, "replyTo", replyTo);
  cJSON_AddStringToObject(data, "result", result == Result::Ok ? "OK" : "REJECTED");
  putOptional(data, "code", codes[static_cast<uint8_t>(result)]);
  addTrip(data, trip);
  char suffix[80];
  robotTopic(suffix, robot.id, "down");
  publish(suffix, data);
}

void LiftController::reportTrip(const Trip &trip) {
  const Robot *robot = findRobot(trip.robotId);
  if (!robot || !robot->subscribed || !robot->session[0]) return;
  cJSON *data = message("TRIP_STATE", robot->id, robot->session);
  if (!data) return;
  addTrip(data, &trip);
  char suffix[80];
  robotTopic(suffix, robot->id, "down");
  publish(suffix, data);
}

void LiftController::addTrip(cJSON *data, const Trip *trip) {
  if (!trip) {
    cJSON_AddNullToObject(data, "trip");
    return;
  }
  static const char *const stages[] = {
    "", "QUEUED", "CALLING", "ARRIVED", "DOOR_OPENED", "ENTERING", "ENTERED",
    "EXITING", "EXITED", "COMPLETED", "SKIPPED", "FAILED", "RECOVERY"
  };
  cJSON *details = cJSON_AddObjectToObject(data, "trip");
  if (!details) return;
  cJSON_AddStringToObject(details, "requestId", trip->requestId);
  cJSON_AddStringToObject(details, "tripId", trip->tripId);
  cJSON_AddNumberToObject(details, "tripRev", trip->rev);
  putFloor(details, "pickupFloor", trip->pickup);
  putFloor(details, "destinationFloor", trip->destination);
  cJSON_AddStringToObject(details, "phase", phase(*trip));
  putFloor(details, "targetFloor", target(*trip));
  cJSON_AddStringToObject(details, "stage", stages[static_cast<uint8_t>(trip->stage)]);
  putOptional(details, "grantId", trip->grantId);
  if (trip->grantId[0]) {
    char until[25];
    formatTime(trip->grantUntil, until);
    cJSON_AddStringToObject(details, "grantExpiresAt", until);
  } else {
    cJSON_AddNullToObject(details, "grantExpiresAt");
  }
  putOptional(details, "reason", reasonText(trip->reason));
}

void LiftController::serviceTrips() {
  const int64_t utc = utcMs();
  for (Trip &pending : journal_.trips) {
    if (pending.stage != Stage::Queued) continue;
    const Robot *robot = findRobot(pending.robotId);
    if (!robot) {
      changeStage(pending, Stage::Skipped, Reason::BindingRevoked);
    } else if (!linked(robot)) {
      const size_t slot = &pending - journal_.trips;
      if (now_ - queuedSince_[slot] >= kPingTimeoutMs) changeStage(pending, Stage::Skipped, Reason::RobotLinkLost);
    }
  }
  Trip *trip = activeTrip();
  const LiftFeedback feedback = panel_.feedback();
  const bool nativeButtons = panel_.manualFloorButtonsEnabled();
  if (!trip) {
    if (!floorCallsAvailable(feedback) || (!nativeButtons && (!feedback.thresholdClear || !feedback.cabinClear))) return;
    Trip *first = nullptr;
    for (Trip &pending : journal_.trips) {
      if (pending.stage == Stage::Queued && (!first || pending.order < first->order)) first = &pending;
    }
    if (first && linked(findRobot(first->robotId))) changeStage(*first, Stage::Calling);
    return;
  }
  if (trip->stage == Stage::Recovery) return;
  if (!floorCallsAvailable(feedback)) {
    abortActive(Reason::ControllerFault);
    return;
  }
  if (!linked(findRobot(trip->robotId))) {
    abortActive(Reason::RobotLinkLost);
    return;
  }
  if (nativeButtons) {
    serviceNativePickup(*trip);
    return;
  }
  const bool atTarget = arrival(*trip, feedback);
  if (trip->stage == Stage::Calling) {
    if (atTarget) {
      panel_.release();
      changeStage(*trip, Stage::Arrived);
    } else if (now_ - stageStartedAt_ >= config_.arrivalTimeoutMs) {
      abortActive(trip->dropoff ? Reason::ControllerFault : Reason::PickupTimeout);
    } else if (rfidConfirmsFloor(target(*trip))) {
      // In the target zone, wait for an independent stopped confirmation.
      panel_.release();
    } else {
      panel_.request(target(*trip), false);
    }
    return;
  }
  if (!atTarget) {
    abortActive(Reason::PositionUncertain);
    return;
  }
  if (now_ - stageStartedAt_ >= config_.boardingTimeoutMs) {
    abortActive(trip->dropoff ? Reason::PositionUncertain : Reason::PickupTimeout);
    return;
  }
  if ((trip->stage == Stage::Entering || trip->stage == Stage::Exiting) && !feedback.doorOpen) {
    abortActive(Reason::PositionUncertain);
    return;
  }
  if (trip->stage == Stage::Entered && feedback.thresholdClear) {
    if (feedback.cabinClear) {
      abortActive(Reason::PositionUncertain);
      return;
    }
    panel_.release();
    trip->dropoff = true;
    trip->acceptedGrant[0] = '\0';
    trip->crossingConfirmed = false;
    changeStage(*trip, Stage::Calling);
    return;
  }
  if (trip->stage == Stage::Exited && feedback.thresholdClear && feedback.cabinClear) {
    panel_.release();
    changeStage(*trip, Stage::Completed);
    return;
  }
  panel_.request(0, true);
  if (trip->stage == Stage::Arrived && feedback.doorOpen && feedback.thresholdClear && panel_.outputActive(24)) {
    newUuid(trip->grantId);
    trip->grantUntil = utc + kGrantMs;
    changeStage(*trip, Stage::DoorOpened);
  } else if (trip->stage == Stage::DoorOpened && (!feedback.doorOpen || !feedback.thresholdClear)) {
    changeStage(*trip, Stage::Arrived);
  } else if (trip->stage == Stage::DoorOpened && utc >= trip->grantUntil) {
    abortActive(trip->dropoff ? Reason::PositionUncertain : Reason::PickupTimeout);
  }
}

void LiftController::serviceNativePickup(Trip &trip) {
  if (!isNativePickup(trip)) {
    abortActive(Reason::ControllerFault);
    return;
  }
  if (now_ - stageStartedAt_ >= config_.arrivalTimeoutMs) {
    abortActive(Reason::PickupTimeout);
    return;
  }
  const ManualFloorResult result = pollNativeFloorCall(trip.pickup);
  if (result == ManualFloorResult::Pressed) {
    // RFID confirms the floor request. The native button profile cannot verify a stop for crossing.
    abortActive(Reason::PositionUncertain);
  } else if (result == ManualFloorResult::Aborted) {
    abortActive(Reason::ControllerFault);
  }
}

void LiftController::setStage(Trip &trip, Stage stage, Reason reason) {
  trip.stage = stage;
  trip.reason = reason;
  ++trip.rev;
  if (stage == Stage::Queued) queuedSince_[&trip - journal_.trips] = now_;
  else stageStartedAt_ = now_;
  if (stage != Stage::DoorOpened && stage != Stage::Entering && stage != Stage::Exiting) {
    if (stage != Stage::Entered && stage != Stage::Exited) {
      trip.grantId[0] = '\0';
      trip.grantUntil = 0;
    }
  }
  if (finished(stage)) trip.completedAt = utcMs();
}

void LiftController::changeStage(Trip &trip, Stage stage, Reason reason) {
  if (trip.stage == stage && trip.reason == reason) return;
  setStage(trip, stage, reason);
  if (persist() && online_) reportTrip(trip);
}

void LiftController::abortActive(Reason reason) {
  panel_.release();
  Trip *trip = activeTrip();
  if (!trip || trip->stage == Stage::Recovery) return;
  if (isNativePickup(*trip)) {
    changeStage(*trip, Stage::Skipped, reason);
    return;
  }
  const LiftFeedback feedback = panel_.feedback();
  const bool beforeEntry = trip->stage == Stage::Calling || trip->stage == Stage::Arrived || trip->stage == Stage::DoorOpened;
  const bool outside = !trip->dropoff && beforeEntry && feedback.valid && feedback.permit &&
                       feedback.thresholdClear && feedback.cabinClear;
  if (outside && (reason == Reason::RobotLinkLost || reason == Reason::PickupTimeout)) {
    changeStage(*trip, Stage::Skipped, reason);
  } else {
    changeStage(*trip, Stage::Recovery, reason);
  }
}

void LiftController::locallyClearRecovery() {
  Trip *trip = activeTrip();
  const LiftFeedback feedback = panel_.feedback();
  if (!trip || trip->stage != Stage::Recovery || !persistenceOk_ || !panel_.healthy() ||
      !feedback.valid || !feedback.configured || !feedback.stopped || !feedback.permit ||
      !feedback.thresholdClear || !feedback.cabinClear || utcMs() < 1704067200000LL) {
    log_.println("RECOVERY retained; verify feedback and clock locally.");
    return;
  }
  panel_.release();
  changeStage(*trip, Stage::Failed, trip->reason);
}

void LiftController::reportState() {
  const LiftFeedback feedback = panel_.feedback();
  const uint8_t reportedFloor = floorStable_ ? floor_ : 0;
  const bool feedbackKnown = feedback.valid && feedback.configured;
  const Input8State input8 = panel_.input8();
  bool doorOutputOn = false;
  const bool doorOutputKnown = panel_.readDoorOutput(doorOutputOn);
  uint8_t door = 0;
  if (feedbackKnown) {
    door = feedback.doorOpen ? 1 : feedback.doorClosed ? 2 : 0;
  } else if (!config_.outputsEnabled && !feedback.configured) {
    door = input8 == Input8State::On ? 1 : input8 == Input8State::Off ? 2 : 0;
  }
  const uint8_t stopped = feedbackKnown ? (feedback.stopped ? 1 : 2) : 0;
  const Trip *trip = activeTrip();
  const bool recovery = trip && trip->stage == Stage::Recovery;
  const bool fault = !persistenceOk_ || !panel_.healthy();
  uint8_t status = 0;
  if (recovery) status = 4;
  else if (fault) status = 3;
  else if (floorCallsAvailable(feedback)) status = hasUnfinishedTrip() || manualFloorRunning() ? 2 : 1;
  const bool nativeButtons = panel_.manualFloorButtonsEnabled();
  const RobotPickupStatus pickupStatus = nativeButtons ? robotPickupStatus(feedback) : RobotPickupStatus::NotReady;
  const bool canCallFloor = manualFloorSubscribed_ &&
      (nativeButtons ? pickupStatus == RobotPickupStatus::Ready
                     : !manualFloorRunning() && !hasUnfinishedTrip() && manualFloorReady(feedback));
  const uint32_t signature = reportedFloor | (door << 5) | (stopped << 7) | (status << 9) |
                             (static_cast<uint8_t>(input8) << 12) |
                             (benchArmed() << 14) | (static_cast<uint8_t>(benchResult_) << 15) |
                             (benchSubscribed_ << 18) | ((doorOutputKnown ? (doorOutputOn ? 2 : 1) : 0) << 19) |
                             (static_cast<uint32_t>(canCallFloor) << 21) |
                             (static_cast<uint32_t>(pickupStatus) << 22);
  if (signature == lastStateSignature_ && lastRfidDec_ == reportedRfidDec_ &&
      now_ - lastStateAt_ < kStateIntervalMs) return;

  static const char *const statuses[] = {"NOT_READY", "READY", "BUSY", "ERROR", "RECOVERY"};
  cJSON *data = message("STATE");
  if (!data) return;
  cJSON_AddNumberToObject(data, "stateSeq", ++stateSeq_);
  putFloor(data, "currentFloor", reportedFloor);
  cJSON_AddStringToObject(data, "doorState", door == 1 ? "OPEN" : door == 2 ? "CLOSED" : "UNKNOWN");
  if (stopped) cJSON_AddBoolToObject(data, "carStopped", stopped == 1);
  else cJSON_AddNullToObject(data, "carStopped");
  cJSON_AddStringToObject(data, "controllerStatus", statuses[status]);
  if (nativeButtons) {
    static const char *const pickupStatuses[] = {"NOT_READY", "READY", "BUSY", "ERROR"};
    cJSON_AddStringToObject(data, "robotPickupStatus", pickupStatuses[static_cast<uint8_t>(pickupStatus)]);
  }
  putOptional(data, "faultCode", recovery ? reasonText(trip->reason) : fault ? "CONTROLLER_FAULT" : nullptr);
  char rfidDec[21];
  if (lastRfidDec_ != kNoRfid) {
    snprintf(rfidDec, sizeof(rfidDec), "%llu", static_cast<unsigned long long>(lastRfidDec_));
  }
  putOptional(data, "rfidDec", lastRfidDec_ == kNoRfid ? nullptr : rfidDec);
  if (input8 == Input8State::Unknown) cJSON_AddNullToObject(data, "doorInput8");
  else cJSON_AddBoolToObject(data, "doorInput8", input8 == Input8State::On);
  if (doorOutputKnown) cJSON_AddBoolToObject(data, "doorOutput24", doorOutputOn);
  else cJSON_AddNullToObject(data, "doorOutput24");
  if (benchEnabled()) {
    static const char *const benchResults[] = {
      nullptr, nullptr, "PULSING", "DONE", "REJECTED", "STOPPED", "ENABLED", "TIMING_SAVED"
    };
    cJSON_AddBoolToObject(data, "benchMode", benchSubscribed_);
    cJSON_AddBoolToObject(data, "benchDirect", true);
    cJSON_AddBoolToObject(data, "benchWebControl", true);
    if (timing_) {
      const auto settings = timing_->snapshot();
      cJSON_AddBoolToObject(data, "benchTimingConfig", true);
      cJSON_AddNumberToObject(data, "doOnMs", settings.onMs);
      cJSON_AddNumberToObject(data, "doOffMs", settings.offMs);
    }
    cJSON_AddBoolToObject(data, "benchArmed", benchArmed());
    putOptional(data, "benchWindowId", benchWindowId_);
    putOptional(data, "benchAckId", benchAckId_);
    putOptional(data, "benchResult", benchResults[static_cast<uint8_t>(benchResult_)]);
  } else {
    static const char *const manualResults[] = {
        nullptr, "RUNNING", "ARRIVED", "REJECTED", "CANCELED", "TIMEOUT", "ABORTED", "TIMING_SAVED", "PRESSED"
    };
    cJSON_AddBoolToObject(data, "manualFloorControl", manualFloorSubscribed_);
    cJSON_AddBoolToObject(data, "manualFloorReady", canCallFloor);
    putOptional(data, "manualFloorCommandId", manualFloorCommandId_);
    putFloor(data, "manualFloorTarget", manualFloorTarget_);
    putOptional(data, "manualFloorResult", manualResults[static_cast<uint8_t>(manualFloorResult_)]);
    cJSON_AddBoolToObject(data, "manualTimingConfig", manualFloorSubscribed_ && timing_);
    if (manualFloorSubscribed_ && timing_) {
      const auto settings = timing_->snapshot();
      cJSON_AddNumberToObject(data, "doOnMs", settings.onMs);
      cJSON_AddNumberToObject(data, "doOffMs", settings.offMs);
    }
  }
  if (publish("state", data)) {
    lastStateAt_ = now_;
    lastStateSignature_ = signature;
    reportedRfidDec_ = lastRfidDec_;
  }
}

LiftController::Trip *LiftController::activeTrip() {
  for (Trip &trip : journal_.trips) {
    if (trip.stage != Stage::Unused && trip.stage != Stage::Queued && !finished(trip.stage)) return &trip;
  }
  return nullptr;
}

LiftController::Trip *LiftController::findTrip(const char *robotId, const char *requestId) {
  for (Trip &trip : journal_.trips) {
    if (trip.stage != Stage::Unused && same(trip.robotId, robotId) && same(trip.requestId, requestId)) return &trip;
  }
  return nullptr;
}

LiftController::Robot *LiftController::findRobot(const char *robotId) {
  for (Robot &robot : robots_) if (robot.id[0] && same(robot.id, robotId)) return &robot;
  return nullptr;
}

bool LiftController::linked(const Robot *robot) const {
  return robot && robot->session[0] && robot->pingAt && now_ - robot->lastPingMs < kPingTimeoutMs;
}

bool LiftController::ready() const {
  if (!config_.outputsEnabled || !persistenceOk_ || transportFault_ || !panel_.healthy()) return false;
  const LiftFeedback feedback = panel_.feedback();
  if (!feedback.configured || !feedback.valid || !feedback.permit) return false;
  for (const Trip &trip : journal_.trips) if (trip.stage == Stage::Recovery) return false;
  return true;
}

bool LiftController::arrival(const Trip &trip, const LiftFeedback &feedback) const {
  return feedback.valid && feedback.configured && feedback.permit && feedback.stopped &&
         floorStable_ && rfidConfirmsFloor(target(trip));
}

bool LiftController::rfidConfirmsFloor(uint8_t floor) const {
  return floorConfirmed_ && floor_ == floor && now_ - lastFloorAt_ <= kFloorFreshMs;
}

bool LiftController::finished(Stage stage) {
  return stage == Stage::Completed || stage == Stage::Skipped || stage == Stage::Failed;
}

uint8_t LiftController::target(const Trip &trip) { return trip.dropoff ? trip.destination : trip.pickup; }

const char *LiftController::phase(const Trip &trip) { return trip.dropoff ? "DROPOFF" : "PICKUP"; }

const char *LiftController::reasonText(Reason reason) {
  static const char *const reasons[] = {
    nullptr, "CANNOT_ENTER", "PICKUP_TIMEOUT", "ROBOT_LINK_LOST", "CONTROLLER_FAULT", "BINDING_REVOKED", "POSITION_UNCERTAIN"
  };
  return reasons[static_cast<uint8_t>(reason)];
}
