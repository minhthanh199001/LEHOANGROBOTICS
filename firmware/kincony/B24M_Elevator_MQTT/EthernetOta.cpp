#include "EthernetOta.h"

#include <esp_app_desc.h>
#include <esp_https_server.h>
#include <esp_ota_ops.h>
#include <lwip/sockets.h>
#include <cstring>

#include "LiftController.h"

#if __has_include("EthernetOtaConfig.local.h")
#include "EthernetOtaConfig.local.h"
#define B24M_OTA_PROVISIONED 1
#else
#define B24M_OTA_PROVISIONED 0
#endif

#if B24M_OTA_PROVISIONED

#if defined(CONFIG_APP_ROLLBACK_ENABLE)
extern "C" bool verifyRollbackLater() { return true; }
#endif

namespace {
constexpr uint16_t kPort = 8443;
constexpr uint32_t kBootCheckMs = 120000;
constexpr uint32_t kTransferMs = 360000;
constexpr uint32_t kTransferIdleMs = 30000;
constexpr uint32_t kMaintenanceWaitMs = 8000;
constexpr char kAuthPrefix[] = "Bearer ";
static_assert(sizeof(kOtaToken) == 65, "OTA token must contain 64 hex digits.");

esp_err_t json(httpd_req_t *request, const char *status, const char *body) {
  httpd_resp_set_status(request, status);
  httpd_resp_set_type(request, "application/json");
  httpd_resp_set_hdr(request, "Cache-Control", "no-store");
  httpd_resp_set_hdr(request, "Connection", "close");
  return httpd_resp_sendstr(request, body);
}

bool authorized(httpd_req_t *request) {
  char header[sizeof(kAuthPrefix) + sizeof(kOtaToken) - 1];
  if (httpd_req_get_hdr_value_len(request, "Authorization") != sizeof(header) - 1 ||
      httpd_req_get_hdr_value_str(request, "Authorization", header, sizeof(header)) != ESP_OK ||
      strncmp(header, kAuthPrefix, sizeof(kAuthPrefix) - 1) != 0) return false;

  const char *token = header + sizeof(kAuthPrefix) - 1;
  unsigned difference = 0;
  for (size_t i = 0; i < sizeof(kOtaToken) - 1; ++i) {
    difference |= static_cast<unsigned char>(token[i] ^ kOtaToken[i]);
  }
  return difference == 0;
}

esp_err_t unauthorized(httpd_req_t *request) {
  return json(request, "401 Unauthorized", "{\"error\":\"unauthorized\"}");
}

bool acceptsBin(httpd_req_t *request) {
  char type[40];
  return httpd_req_get_hdr_value_str(request, "Content-Type", type, sizeof(type)) == ESP_OK &&
         strcmp(type, "application/octet-stream") == 0;
}
}  // namespace

void EthernetOta::start(esp_netif_t *ethernet) {
  if (!ethernet || strcmp(moduleId_, kOtaModuleId) != 0) return;
  struct ifreq interface{};
  if (esp_netif_get_netif_impl_name(ethernet, interface.ifr_name) != ESP_OK) return;
  httpd_ssl_config_t config = HTTPD_SSL_CONFIG_DEFAULT();
  config.httpd.if_name = &interface;
  config.httpd.stack_size = 12288;
  config.httpd.max_open_sockets = 2;
  config.httpd.recv_wait_timeout = 8;
  config.httpd.send_wait_timeout = 5;
  config.tls_handshake_timeout_ms = 5000;
  config.port_secure = kPort;
  config.servercert = reinterpret_cast<const uint8_t *>(kOtaCertificate);
  config.servercert_len = sizeof(kOtaCertificate);
  config.prvtkey_pem = reinterpret_cast<const uint8_t *>(kOtaPrivateKey);
  config.prvtkey_len = sizeof(kOtaPrivateKey);
  if (httpd_ssl_start(&server_, &config) != ESP_OK) return;

  httpd_uri_t get{};
  get.uri = "/firmware";
  get.method = HTTP_GET;
  get.handler = getFirmware;
  get.user_ctx = this;
  httpd_uri_t post = get;
  post.method = HTTP_POST;
  post.handler = postFirmware;
  httpd_uri_t diagnostic = get;
  diagnostic.uri = "/diagnostics";
  diagnostic.handler = getDiagnostics;
  if (httpd_register_uri_handler(server_, &get) != ESP_OK ||
      httpd_register_uri_handler(server_, &post) != ESP_OK ||
      httpd_register_uri_handler(server_, &diagnostic) != ESP_OK) {
    httpd_ssl_stop(server_);
    server_ = nullptr;
  }
}

void EthernetOta::service(esp_netif_t *ethernet, bool hasLink, bool panelReady) {
  const uint32_t now = millis();
  if (!server_ && hasLink && static_cast<int32_t>(now - nextStartAt_) >= 0) {
    nextStartAt_ = now + 5000;
    start(ethernet);
  }
#if defined(CONFIG_APP_ROLLBACK_ENABLE)
  static bool verificationDone = false;
  if (!verificationDone) {
    esp_ota_img_states_t imageState;
    const esp_partition_t *running = esp_ota_get_running_partition();
    if (esp_ota_get_state_partition(running, &imageState) != ESP_OK ||
        imageState != ESP_OTA_IMG_PENDING_VERIFY) {
      verificationDone = true;
    } else if (server_ && hasLink && panelReady) {
      verificationDone = esp_ota_mark_app_valid_cancel_rollback() == ESP_OK;
    }
    if (!verificationDone && now >= kBootCheckMs) {
      verificationDone = true;
      esp_ota_mark_app_invalid_rollback_and_reboot();
    }
  }
#endif
}

bool EthernetOta::suspendController(LiftController &controller, uint32_t now) {
  State current = State::Requested;
  if (state_.compare_exchange_strong(current, State::Preparing)) {
    const bool safe = controller.prepareFirmwareUpdate(now);
    current = State::Preparing;
    state_.compare_exchange_strong(current, safe ? State::Approved : State::Rejected);
  }
  current = state_.load();
  if (current == State::Restart && static_cast<int32_t>(now - rebootAt_) >= 0) ESP.restart();
  return current == State::Approved || current == State::Restart;
}

bool EthernetOta::acquireMaintenance() {
  State current = State::Idle;
  if (!state_.compare_exchange_strong(current, State::Requested)) return false;
  const uint32_t started = millis();
  for (;;) {
    current = state_.load();
    if (current == State::Approved) return true;
    if (current == State::Rejected || millis() - started >= kMaintenanceWaitMs) {
      if (state_.compare_exchange_strong(current, State::Idle)) return false;
    }
    vTaskDelay(1);
  }
}

esp_err_t EthernetOta::getFirmware(httpd_req_t *request) {
  if (!authorized(request)) return unauthorized(request);
  const auto &ota = *static_cast<EthernetOta *>(request->user_ctx);
  const esp_partition_t *running = esp_ota_get_running_partition();
  const esp_partition_t *next = esp_ota_get_next_update_partition(nullptr);
  const auto &digest = esp_app_get_description()->app_elf_sha256;
  char build[sizeof(digest) * 2 + 1];
  for (size_t i = 0; i < sizeof(digest); ++i) snprintf(build + 2 * i, 3, "%02x", digest[i]);

  char response[256];
  snprintf(response, sizeof(response),
           "{\"moduleId\":\"%s\",\"slot\":\"ota_%u\",\"maxBytes\":%lu,\"build\":\"%s\",\"ota\":1}",
           ota.moduleId_, static_cast<unsigned>(running->subtype - ESP_PARTITION_SUBTYPE_APP_OTA_0),
           static_cast<unsigned long>(next ? next->size : 0), build);
  return json(request, "200 OK", response);
}

void EthernetOta::recordDiagnostics(const LiftController &controller, bool hasIp, bool clockReady,
                                    IPAddress ip, IPAddress gateway, int64_t utc, uint32_t now) {
  if (lastDiagnosticAt_ && now - lastDiagnosticAt_ < 500) return;
  lastDiagnosticAt_ = now;

  DiagnosticSnapshot snapshot;
  snapshot.mqtt = controller.diagnostics(hasIp, clockReady);
  snapshot.ip = ip;
  snapshot.gateway = gateway;
  snapshot.utc = utc;
  snapshot.uptimeMs = now;
  snapshot.clockReady = clockReady;
  const std::lock_guard<std::mutex> lock(diagnosticMutex_);
  diagnostic_ = snapshot;
}

esp_err_t EthernetOta::getDiagnostics(httpd_req_t *request) {
  if (!authorized(request)) return unauthorized(request);
  auto &ota = *static_cast<EthernetOta *>(request->user_ctx);
  DiagnosticSnapshot snapshot;
  {
    const std::lock_guard<std::mutex> lock(ota.diagnosticMutex_);
    snapshot = ota.diagnostic_;
  }
  const auto &digest = esp_app_get_description()->app_elf_sha256;
  char build[sizeof(digest) * 2 + 1];
  for (size_t i = 0; i < sizeof(digest); ++i) snprintf(build + 2 * i, 3, "%02x", digest[i]);

  const auto &mqtt = snapshot.mqtt;
  const auto &error = mqtt.error;
  const String ip = IPAddress(snapshot.ip).toString();
  const String gateway = IPAddress(snapshot.gateway).toString();
  char response[768];
  const int length = snprintf(response, sizeof(response),
      "{\"moduleId\":\"%s\",\"build\":\"%s\",\"phase\":\"%s\",\"ip\":\"%s\",\"gateway\":\"%s\","
      "\"uptimeMs\":%lu,\"utc\":%lld,\"clockReady\":%s,\"connected\":%s,\"bindingSubscribed\":%s,"
      "\"online\":%s,\"bench\":%s,\"bindingRevision\":%lu,\"lastStateMs\":%lu,"
      "\"connectionAttempts\":%lu,\"disconnects\":%lu,\"lastError\":%d,\"tcpError\":%d,"
      "\"tlsError\":%d,\"socketError\":%d,\"connack\":%d,\"tlsVerifyFlags\":%d,"
      "\"lastDisconnectReason\":\"%s\",\"lastBrokerAckMs\":%lu,\"reconnectDelayMs\":%lu}",
      ota.moduleId_, build, mqtt.phase, ip.c_str(), gateway.c_str(),
      static_cast<unsigned long>(snapshot.uptimeMs), static_cast<long long>(snapshot.utc),
      snapshot.clockReady ? "true" : "false", mqtt.connected ? "true" : "false",
      mqtt.bindingSubscribed ? "true" : "false", mqtt.online ? "true" : "false",
      mqtt.bench ? "true" : "false", static_cast<unsigned long>(mqtt.bindingRevision),
      static_cast<unsigned long>(mqtt.lastStateMs), static_cast<unsigned long>(mqtt.connectionAttempts),
      static_cast<unsigned long>(mqtt.disconnects), error.lastError, error.tcpError, error.tlsError,
      error.socketError, error.connack, error.tlsVerifyFlags, mqtt.lastDisconnectReason,
      static_cast<unsigned long>(mqtt.lastBrokerAckMs), static_cast<unsigned long>(mqtt.reconnectDelayMs));
  if (length < 0 || static_cast<size_t>(length) >= sizeof(response)) {
    return json(request, "500 Internal Server Error", "{\"error\":\"diagnostics unavailable\"}");
  }
  return json(request, "200 OK", response);
}

esp_err_t EthernetOta::postFirmware(httpd_req_t *request) {
  if (!authorized(request)) return unauthorized(request);
  return static_cast<EthernetOta *>(request->user_ctx)->upload(request);
}

esp_err_t EthernetOta::upload(httpd_req_t *request) {
  if (!acceptsBin(request)) {
    return json(request, "415 Unsupported Media Type", "{\"error\":\"send app bin as application/octet-stream\"}");
  }
  const esp_partition_t *next = esp_ota_get_next_update_partition(nullptr);
  if (!next || next == esp_ota_get_running_partition() ||
      request->content_len < 256 || request->content_len > next->size) {
    return json(request, "413 Payload Too Large", "{\"error\":\"app bin does not fit the OTA partition\"}");
  }
  if (!acquireMaintenance()) {
    return json(request, "409 Conflict", "{\"error\":\"controller not safe to update; stop Test DO and finish active trips\"}");
  }

  esp_ota_handle_t handle;
  if (esp_ota_begin(next, request->content_len, &handle) != ESP_OK) {
    state_.store(State::Idle);
    return json(request, "409 Conflict", "{\"error\":\"could not start OTA slot write\"}");
  }

  const uint32_t started = millis();
  uint32_t lastProgressAt = started;
  uint8_t buffer[4096];
  size_t remaining = request->content_len;
  size_t markerOffset = 0;
  bool matchingImage = false;
  bool ok = true;
  while (remaining && millis() - started < kTransferMs) {
    const int length = httpd_req_recv(request, reinterpret_cast<char *>(buffer), min(remaining, sizeof(buffer)));
    if (length == HTTPD_SOCK_ERR_TIMEOUT && millis() - lastProgressAt < kTransferIdleMs) continue;
    if (length <= 0 || (remaining == request->content_len && buffer[0] != 0xe9)) {
      ok = false;
      break;
    }

    for (int i = 0; i < length && !matchingImage; ++i) {
      // The marker starts with B, which never recurs in its prefix or lowercase module ID.
      if (buffer[i] == static_cast<uint8_t>(kOtaMarker[markerOffset])) {
        matchingImage = ++markerOffset == sizeof(kOtaMarker);
      } else {
        markerOffset = buffer[i] == kOtaMarker[0] ? 1 : 0;
      }
    }
    if (esp_ota_write(handle, buffer, length) != ESP_OK) {
      ok = false;
      break;
    }
    remaining -= length;
    lastProgressAt = millis();
  }

  if (!ok || remaining || !matchingImage) {
    esp_ota_abort(handle);
    state_.store(State::Idle);
    return json(request, "422 Unprocessable Entity", "{\"error\":\"incomplete firmware or wrong B24M module\"}");
  }
  if (esp_ota_end(handle) != ESP_OK || esp_ota_set_boot_partition(next) != ESP_OK) {
    state_.store(State::Idle);
    return json(request, "422 Unprocessable Entity", "{\"error\":\"firmware validation failed\"}");
  }

  const esp_err_t response = json(request, "200 OK", "{\"ok\":true,\"restarting\":true}");
  rebootAt_ = millis() + 300;
  state_.store(State::Restart);
  return response;
}

#else

void EthernetOta::service(esp_netif_t *, bool, bool) {}
void EthernetOta::recordDiagnostics(const LiftController &, bool, bool, IPAddress, IPAddress, int64_t, uint32_t) {}
bool EthernetOta::suspendController(LiftController &, uint32_t) { return false; }

#endif
