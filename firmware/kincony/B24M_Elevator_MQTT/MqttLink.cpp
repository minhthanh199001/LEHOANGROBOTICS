#include "MqttLink.h"

#include <cstdlib>
#include <cstring>
#include <freertos/task.h>
#include <sdkconfig.h>

#if CONFIG_MBEDTLS_CERTIFICATE_BUNDLE
#include <esp_crt_bundle.h>
#endif

namespace {
constexpr size_t kQueueDepth = 16;
constexpr int kMqttQos = 1;
constexpr int kKeepAliveSeconds = 15;
constexpr int kNetworkTimeoutMs = 8000;
constexpr uint32_t kOfflineAckWaitMs = 1500;
constexpr int kInvalidConfiguration = -1000;
constexpr int kResourceFailure = -1001;
constexpr int kQueueOverflow = -1002;
constexpr int kInvalidPacket = -1003;
constexpr int kTransportError = -1004;
constexpr int kOutboxExpired = -1005;

bool validText(const char* text, size_t capacity) {
  return text && *text && strnlen(text, capacity) < capacity;
}
}  // namespace

MqttLink::~MqttLink() {
  stop();
  if (events_) {
    vQueueDelete(events_);
  }
}

bool MqttLink::start(const char* uri, const char* clientId, const char* user,
                     const char* password, const char* caPem, const char* willTopic,
                     const char* willJson) {
  stop();

  if (!uri || std::strncmp(uri, "wss://", 6) != 0 || !uri[6] || !clientId || !*clientId ||
      !validText(willTopic, kTopicSize) || !validText(willJson, kPayloadSize)) {
    recordFault(kInvalidConfiguration);
    return false;
  }

  if (!events_) {
    events_ = xQueueCreate(kQueueDepth, sizeof(Event));
    if (!events_) {
      recordFault(kResourceFailure);
      return false;
    }
  }

  esp_mqtt_client_config_t config{};
  config.broker.address.uri = uri;
  config.broker.verification.skip_cert_common_name_check = false;
  if (caPem && *caPem) {
    certificate_ = strdup(caPem);
    if (!certificate_) {
      recordFault(kResourceFailure);
      return false;
    }
    config.broker.verification.certificate = certificate_;
  } else {
#if CONFIG_MBEDTLS_CERTIFICATE_BUNDLE
    config.broker.verification.crt_bundle_attach = esp_crt_bundle_attach;
#else
    recordFault(kInvalidConfiguration);
    return false;
#endif
  }

  config.credentials.client_id = clientId;
  config.credentials.username = user && *user ? user : nullptr;
  config.credentials.authentication.password = password && *password ? password : nullptr;
  config.session.protocol_ver = MQTT_PROTOCOL_V_3_1_1;
  config.session.disable_clean_session = false;
  config.session.keepalive = kKeepAliveSeconds;
  std::strcpy(willTopic_, willTopic);
  std::strcpy(willPayload_, willJson);
  config.session.last_will.topic = willTopic_;
  config.session.last_will.msg = willPayload_;
  config.session.last_will.qos = kMqttQos;
  config.session.last_will.retain = true;
  config.network.disable_auto_reconnect = true;
  config.network.timeout_ms = kNetworkTimeoutMs;
  config.buffer.size = 1024;
  config.buffer.out_size = kTopicSize + kPayloadSize + 32;
  config.outbox.limit = 16384;

  client_ = esp_mqtt_client_init(&config);
  if (!client_) {
    stop();
    recordFault(kResourceFailure);
    return false;
  }

  esp_err_t result = esp_mqtt_client_register_event(client_, MQTT_EVENT_ANY, onEvent, this);
  if (result == ESP_OK) {
    accepting_.store(true);
    result = esp_mqtt_client_start(client_);
  }
  if (result != ESP_OK) {
    stop();
    recordFault(result);
    return false;
  }
  return true;
}

void MqttLink::stop() {
  accepting_.store(false);
  if (client_) {
    // A graceful MQTT DISCONNECT suppresses the broker's Last Will.
    if (connected_.load()) {
      lastPubAck_.store(0);
      const int id = esp_mqtt_client_enqueue(client_, willTopic_, willPayload_, 0,
                                             kMqttQos, true, true);
      if (id > 0) {
        const TickType_t started = xTaskGetTickCount();
        while (connected_.load() && lastPubAck_.load() != id &&
               xTaskGetTickCount() - started < pdMS_TO_TICKS(kOfflineAckWaitMs)) {
          vTaskDelay(1);
        }
      }
    }
    esp_mqtt_client_stop(client_);
    esp_mqtt_client_destroy(client_);
    client_ = nullptr;
  }
  if (events_) {
    xQueueReset(events_);
  }
  std::free(certificate_);
  certificate_ = nullptr;
  connected_.store(false);
  disconnected_.store(false);
  fault_.store(0);
  lastPubAck_.store(0);
  publishedAcks_.store(0, std::memory_order_relaxed);
  terminalReported_ = false;
  pendingLength_ = -1;
  pendingOffset_ = 0;
}

bool MqttLink::canSend() const {
  return client_ && connected_.load() && !fault_.load() && !disconnected_.load();
}

int MqttLink::subscribe(const char* topic) {
  if (!canSend() || !validText(topic, kTopicSize)) {
    return -1;
  }
  return esp_mqtt_client_subscribe_single(client_, topic, kMqttQos);
}

int MqttLink::unsubscribe(const char* topic) {
  if (!canSend() || !validText(topic, kTopicSize)) {
    return -1;
  }
  return esp_mqtt_client_unsubscribe(client_, topic);
}

bool MqttLink::publish(const char* topic, const char* payload, bool retain) {
  if (!canSend() || !validText(topic, kTopicSize) || !payload) {
    return false;
  }
  const size_t length = strnlen(payload, kPayloadSize);
  return length < kPayloadSize &&
         esp_mqtt_client_enqueue(client_, topic, payload, length, kMqttQos, retain, true) > 0;
}

bool MqttLink::poll(Event& event) {
  if (fault_.load() || disconnected_.load()) {
    return pollTerminal(event);
  }
  if (!events_ || xQueueReceive(events_, &event, 0) != pdTRUE) {
    return false;
  }
  if (fault_.load() || disconnected_.load()) {
    return pollTerminal(event);
  }
  return true;
}

bool MqttLink::pollTerminal(Event& event) {
  if (terminalReported_) {
    return false;
  }
  terminalReported_ = true;
  const int fault = fault_.load();
  event.kind = fault ? Kind::Fault : Kind::Disconnected;
  event.id = fault;
  event.retained = false;
  event.qosOne = false;
  event.accepted = false;
  event.topic[0] = '\0';
  event.payload[0] = '\0';
  return true;
}

void MqttLink::onEvent(void* context, esp_event_base_t, int32_t id, void* data) {
  if (!data) {
    return;
  }
  auto& link = *static_cast<MqttLink*>(context);
  const auto& event = *static_cast<const esp_mqtt_event_t*>(data);
  if (id == MQTT_EVENT_PUBLISHED) {
    link.lastPubAck_.store(event.msg_id);
    link.publishedAcks_.fetch_add(1, std::memory_order_relaxed);
    return;
  }
  if (id == MQTT_EVENT_DISCONNECTED) {
    if (link.accepting_.load()) {
      link.disconnected_.store(true);
    }
    link.connected_.store(false);
    return;
  }
  if (link.accepting_.load() && !link.fault_.load() && !link.disconnected_.load()) {
    link.handleEvent(id, event);
  }
}

void MqttLink::handleEvent(int32_t id, const esp_mqtt_event_t& event) {
  switch (id) {
    case MQTT_EVENT_CONNECTED:
      if (event.session_present) {
        recordFault(kInvalidPacket);
        break;
      }
      connected_.store(true);
      queueStatus(Kind::Connected, 0);
      break;

    case MQTT_EVENT_SUBSCRIBED:
      queueStatus(Kind::SubscribeAck, event.msg_id,
                  event.data && event.data_len == 1 &&
                      static_cast<uint8_t>(event.data[0]) == kMqttQos &&
                      (!event.error_handle || event.error_handle->error_type == MQTT_ERROR_TYPE_NONE));
      break;

    case MQTT_EVENT_UNSUBSCRIBED:
      queueStatus(Kind::UnsubscribeAck, event.msg_id);
      break;

    case MQTT_EVENT_DATA:
      handleData(event);
      break;

    case MQTT_EVENT_ERROR:
      recordFault(event.error_handle && event.error_handle->esp_tls_last_esp_err
                      ? event.error_handle->esp_tls_last_esp_err
                      : kTransportError, event.error_handle);
      break;

    case MQTT_EVENT_DELETED:
      recordFault(kOutboxExpired);
      break;

    default:
      break;
  }
}

void MqttLink::handleData(const esp_mqtt_event_t& event) {
  const int offset = event.current_data_offset;
  const int length = event.data_len;
  const int total = event.total_data_len;
  if (total < 0 || total >= static_cast<int>(kPayloadSize) || offset < 0 || offset > total ||
      length < 0 || length > total - offset ||
      (length && (!event.data || std::memchr(event.data, '\0', length)))) {
    recordFault(kInvalidPacket);
    return;
  }

  const bool firstChunk = pendingLength_ == -1;
  if (firstChunk) {
    if (offset != 0 || !event.topic || event.topic_len <= 0 ||
        event.topic_len >= static_cast<int>(kTopicSize) ||
        std::memchr(event.topic, '\0', event.topic_len)) {
      recordFault(kInvalidPacket);
      return;
    }
    scratch_.kind = Kind::Data;
    scratch_.id = event.msg_id;
    scratch_.retained = event.retain;
    scratch_.qosOne = event.qos == kMqttQos;
    scratch_.accepted = true;
    std::memcpy(scratch_.topic, event.topic, event.topic_len);
    scratch_.topic[event.topic_len] = '\0';
    pendingLength_ = total;
    pendingOffset_ = 0;
  }

  if (pendingLength_ != total || pendingOffset_ != offset || scratch_.id != event.msg_id ||
      (length == 0 && !firstChunk)) {
    recordFault(kInvalidPacket);
    return;
  }
  if (length) {
    std::memcpy(scratch_.payload + offset, event.data, length);
  }
  pendingOffset_ += length;
  if (pendingOffset_ == pendingLength_) {
    scratch_.payload[pendingLength_] = '\0';
    pendingLength_ = -1;
    queueEvent();
  }
}

void MqttLink::queueStatus(Kind kind, int id, bool accepted) {
  if (pendingLength_ != -1) {
    recordFault(kInvalidPacket);
    return;
  }
  scratch_.kind = kind;
  scratch_.id = id;
  scratch_.retained = false;
  scratch_.qosOne = false;
  scratch_.accepted = accepted;
  scratch_.topic[0] = '\0';
  scratch_.payload[0] = '\0';
  queueEvent();
}

void MqttLink::queueEvent() {
  if (xQueueSend(events_, &scratch_, 0) != pdTRUE) {
    recordFault(kQueueOverflow);
  }
}

MqttLink::DiagnosticError MqttLink::diagnosticError() const {
  const std::lock_guard<std::mutex> lock(diagnosticMutex_);
  return diagnosticError_;
}

void MqttLink::recordFault(int id, const esp_mqtt_error_codes_t *details) {
  int noFault = 0;
  if (!fault_.compare_exchange_strong(noFault, id)) return;

  DiagnosticError error;
  error.lastError = id;
  if (details && details->error_type == MQTT_ERROR_TYPE_TCP_TRANSPORT) {
    error.tcpError = details->esp_tls_last_esp_err;
    error.tlsError = details->esp_tls_stack_err;
    error.socketError = details->esp_transport_sock_errno;
    error.tlsVerifyFlags = details->esp_tls_cert_verify_flags;
  } else if (details && details->error_type == MQTT_ERROR_TYPE_CONNECTION_REFUSED) {
    error.connack = details->connect_return_code;
  }
  const std::lock_guard<std::mutex> lock(diagnosticMutex_);
  diagnosticError_ = error;
}
