#pragma once

#include <Arduino.h>
#include <Preferences.h>

#include "LiftPanel.h"
#include "LiftProtocol.h"
#include "MqttLink.h"

class TimingWeb;

struct LiftConfig {
  const char *moduleId;
  const char *storeId;
  const char *elevatorId;
  const char *brokerUri;
  const char *brokerUser;
  const char *brokerPassword;
  const char *brokerCaPem;
  bool outputsEnabled;
  uint32_t arrivalTimeoutMs;
  uint32_t boardingTimeoutMs;
  bool benchTestsEnabled = false;
};

class LiftController {
 public:
  LiftController(const LiftConfig &config, LiftPanel &panel, Stream &log, TimingWeb *timing = nullptr);
  void begin();
  void observeFloor(uint64_t number, uint32_t now);
  void tick(uint32_t now, bool networkReady, bool clockReady);
  struct Diagnostics {
    const char *phase = "WAITING_NETWORK";
    const char *lastDisconnectReason = "NONE";
    MqttLink::DiagnosticError error;
    uint32_t bindingRevision = 0;
    uint32_t lastStateMs = 0;
    uint32_t connectionAttempts = 0;
    uint32_t disconnects = 0;
    uint32_t lastBrokerAckMs = 0;
    uint32_t reconnectDelayMs = 0;
    bool connected = false;
    bool bindingSubscribed = false;
    bool online = false;
    bool bench = false;
  };
  Diagnostics diagnostics(bool networkReady, bool clockReady) const;
  void locallyClearRecovery();
  // Use from the controller loop. Suspend tick() and local commands until the update finishes.
  bool prepareFirmwareUpdate(uint32_t now);

 private:
  enum class Stage : uint8_t {
    Unused, Queued, Calling, Arrived, DoorOpened, Entering, Entered,
    Exiting, Exited, Completed, Skipped, Failed, Recovery
  };
  enum class Reason : uint8_t {
    None, CannotEnter, PickupTimeout, RobotLinkLost, ControllerFault, BindingRevoked, PositionUncertain
  };
  enum class Result : uint8_t {
    Ok, BadPayload, UnsupportedVersion, Expired, NotBound, NotSynced, InvalidFloor, NotReady,
    RobotBusy, UnknownTrip, OutOfOrder, GrantExpired, Unsafe, IdConflict, LegacyPickupOnly
  };

  struct Trip {
    char robotId[65];
    char requestId[37];
    char tripId[37];
    char grantId[37];
    char acceptedGrant[37];
    int64_t grantUntil;
    int64_t createdAt;
    int64_t completedAt;
    uint64_t order;
    uint32_t rev;
    Stage stage;
    Reason reason;
    uint8_t pickup;
    uint8_t destination;
    bool dropoff;
    bool crossingConfirmed;
  };
  struct AckRecord {
    char msgId[37];
    char ackId[37];
    char robotId[65];
    char controllerSession[37];
    uint8_t digest[32];
    Result result;
    int64_t acceptedAt;
    Trip snapshot;
  };
  struct Journal {
    uint32_t magic;
    char moduleId[65];
    char storeId[65];
    char elevatorId[65];
    uint64_t nextOrder;
    Trip trips[24];
    AckRecord acks[96];
  };
  struct Robot {
    char id[65];
    char session[37];
    char retiredSessions[8][37];
    int64_t retiredUntil[8];
    int subId;
    bool subscribed;
    int64_t syncAt;
    int64_t pingAt;
    uint32_t lastPingMs;
  };

  static constexpr size_t kRobotLimit = 8;
  static constexpr uint32_t kPingTimeoutMs = 6000;
  static constexpr uint32_t kStateIntervalMs = 2000;
  static constexpr uint32_t kInitialRetryMs = 4000;
  static constexpr uint32_t kGrantMs = 10000;
  static constexpr uint32_t kFloorFreshMs = 2000;
  static constexpr uint32_t kRfidStableMs = 3000;
  static constexpr uint64_t kNoRfid = UINT64_MAX;
  enum class BenchResult : uint8_t { None, Pending, Pulsing, Done, Rejected, Stopped, Enabled, TimingSaved };
  enum class ManualFloorResult : uint8_t {
    None, Running, Arrived, Rejected, Canceled, Timeout, Aborted, TimingSaved, Pressed
  };
  enum class RobotPickupStatus : uint8_t { NotReady, Ready, Busy, Error };
  static constexpr int64_t kHistoryMs = 24LL * 60 * 60 * 1000;

  const LiftConfig &config_;
  LiftPanel &panel_;
  Stream &log_;
  TimingWeb *const timing_;
  Preferences storage_;
  Journal journal_{};
  MqttLink mqtt_;
  MqttLink::Event event_{};
  Robot robots_[kRobotLimit]{};
  uint32_t queuedSince_[24]{};
  uint32_t bindingRevision_ = 0;
  uint32_t stateSeq_ = 0;
  uint32_t now_ = 0;
  uint32_t reconnectAt_ = 0;
  uint32_t retryDelayMs_ = kInitialRetryMs;
  uint32_t connectStartedAt_ = 0;
  uint32_t linkPhaseAt_ = 0;
  uint32_t onlineAt_ = 0;
  uint32_t lastBrokerAckAt_ = 0;
  uint32_t publishedAcks_ = 0;
  uint32_t connectionAttempts_ = 0;
  uint32_t disconnects_ = 0;
  uint32_t lastBindingRequestAt_ = 0;
  uint32_t bindingRequestedAt_ = 0;
  uint32_t lastStateAt_ = 0;
  uint32_t stageStartedAt_ = 0;
  uint32_t lastFloorAt_ = 0;
  uint32_t floorSeenSince_ = 0;
  uint32_t lastStateSignature_ = UINT32_MAX;
  uint64_t lastRfidDec_ = kNoRfid;
  uint64_t reportedRfidDec_ = kNoRfid;
  uint8_t floor_ = 0;
  bool floorConfirmed_ = false;
  bool floorStable_ = false;
  bool hasClient_ = false;
  bool connected_ = false;
  bool online_ = false;
  bool interruptedNativePickup_ = false;
  const char *transportFault_ = nullptr;
  const char *lastDisconnectReason_ = "NONE";
  bool persistenceOk_ = false;
  bool settingsOk_ = false;
  int bindingSub_ = -1;
  bool bindingSubscribed_ = false;
  int benchSub_ = -1;
  bool benchSubscribed_ = false;
  char benchWindowId_[37]{};
  int64_t lastBenchCommandAt_ = 0;
  int64_t lastBenchStopAt_ = 0;
  char benchAckId_[37]{};
  uint8_t benchChannel_ = 0;
  BenchResult benchResult_ = BenchResult::None;
  int manualFloorSub_ = -1;
  bool manualFloorSubscribed_ = false;
  uint32_t manualFloorSubscribeAt_ = 0;
  char manualFloorCommandId_[37]{};
  int64_t lastManualFloorCommandAt_ = 0;
  uint32_t manualFloorStartedAt_ = 0;
  uint8_t manualFloorTarget_ = 0;
  ManualFloorResult manualFloorResult_ = ManualFloorResult::None;
  char session_[37]{};
  char bindingRequestId_[37]{};
  char base_[200]{};
  char will_[512]{};

  bool persist();
  void startLink();
  void scheduleReconnect();
  void disconnect(const char *reason);
  bool robotSubscriptionsReady() const;
  bool brokerAlive();
  void handleEvent();
  void handleData(const char *topic, const char *payload, bool qosOne);
  bool benchEnabled() const;
  bool benchArmed() const;
  void disableBenchOutputs();
  bool benchAtTarget() const;
  void serviceBench();
  void handleBenchPulse(const cJSON *data);
  void subscribeManualFloor();
  void handleManualFloor(const cJSON *data);
  void startNativeFloorCall(const char *commandId, uint8_t floor);
  ManualFloorResult pollNativeFloorCall(uint8_t floor);
  void serviceManualFloor();
  void stopManualFloor(ManualFloorResult result);
  bool manualFloorRunning() const;
  bool manualFloorReady(const LiftFeedback &feedback) const;
  bool floorCallsAvailable(const LiftFeedback &feedback) const;
  bool isNativePickup(const Trip &trip) const;
  RobotPickupStatus robotPickupStatus(const LiftFeedback &feedback) const;
  bool hasUnfinishedTrip() const;
  bool publish(const char *suffix, cJSON *message, bool retain = false);
  cJSON *message(const char *type, const char *robotId = nullptr, const char *robotSession = nullptr) const;
  void askForBinding();
  void applyBinding(const cJSON *data);
  void updateOnline();
  void reportState();
  void reportTrip(const Trip &trip);
  void sendAck(const Robot &robot, const char *replyTo, Result result, const Trip *trip = nullptr,
               const AckRecord *saved = nullptr);
  void handleRobot(Robot &robot, const cJSON *data, const char *payload);
  void durableAck(AckRecord &record, const Robot &robot, const char *msgId, const uint8_t *digest,
                  Result result, const Trip *trip, bool changed);
  const AckRecord *findLegacyPickupRequest(const char *robotId, const char *requestId, int64_t utc) const;
  Result handleStatus(const cJSON *data, Trip &trip, const Robot &robot, bool &changed);
  void serviceTrips();
  void serviceNativePickup(Trip &trip);
  void setStage(Trip &trip, Stage stage, Reason reason = Reason::None);
  void changeStage(Trip &trip, Stage stage, Reason reason = Reason::None);
  void abortActive(Reason reason);
  Trip *activeTrip();
  Trip *findTrip(const char *robotId, const char *requestId);
  Robot *findRobot(const char *robotId);
  bool linked(const Robot *robot) const;
  bool ready() const;
  bool arrival(const Trip &trip, const LiftFeedback &feedback) const;
  bool rfidConfirmsFloor(uint8_t floor) const;
  static bool finished(Stage stage);
  static uint8_t target(const Trip &trip);
  static const char *phase(const Trip &trip);
  static const char *reasonText(Reason reason);
  static void addTrip(cJSON *data, const Trip *trip);
};
