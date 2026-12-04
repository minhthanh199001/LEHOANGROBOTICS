#pragma once

#include <atomic>
#include <mutex>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>
#include <mqtt_client.h>

class MqttLink {
 public:
  static constexpr size_t kTopicSize = 256;
  static constexpr size_t kPayloadSize = 2048;

  enum class Kind { Connected, Disconnected, SubscribeAck, UnsubscribeAck, Data, Fault };

  struct Event {
    Kind kind;
    int id;
    bool retained;
    bool qosOne;
    bool accepted;
    char topic[kTopicSize];
    char payload[kPayloadSize];
  };

  struct DiagnosticError {
    int lastError = 0;
    int tcpError = 0;
    int tlsError = 0;
    int socketError = 0;
    int connack = -1;
    int tlsVerifyFlags = 0;
  };

  ~MqttLink();
  DiagnosticError diagnosticError() const;
  uint32_t publishedAcks() const { return publishedAcks_.load(std::memory_order_relaxed); }

  // Call from one application task. MQTT callbacks post events from their own task.
  bool start(const char* uri, const char* clientId, const char* user, const char* password,
             const char* caPem, const char* willTopic, const char* willJson);
  void stop();
  int subscribe(const char* topic);
  int unsubscribe(const char* topic);
  bool publish(const char* topic, const char* payload, bool retain = false);
  bool poll(Event& event);

 private:
  static void onEvent(void* context, esp_event_base_t base, int32_t id, void* data);
  void handleEvent(int32_t id, const esp_mqtt_event_t& event);
  void handleData(const esp_mqtt_event_t& event);
  void queueStatus(Kind kind, int id, bool accepted = true);
  void queueEvent();
  void recordFault(int id, const esp_mqtt_error_codes_t *details = nullptr);
  bool pollTerminal(Event& event);
  bool canSend() const;

  esp_mqtt_client_handle_t client_ = nullptr;
  QueueHandle_t events_ = nullptr;
  char* certificate_ = nullptr;
  char willTopic_[kTopicSize]{};
  char willPayload_[kPayloadSize]{};
  std::atomic<bool> accepting_{false};
  std::atomic<bool> connected_{false};
  std::atomic<bool> disconnected_{false};
  std::atomic<int> fault_{0};
  std::atomic<int> lastPubAck_{0};
  std::atomic<uint32_t> publishedAcks_{0};
  bool terminalReported_ = false;
  mutable std::mutex diagnosticMutex_;
  DiagnosticError diagnosticError_;

  // Used only by the MQTT task while the client is running.
  Event scratch_{};
  int pendingLength_ = -1;
  int pendingOffset_ = 0;
};
