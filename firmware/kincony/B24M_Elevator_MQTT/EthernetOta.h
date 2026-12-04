#pragma once

#include <Arduino.h>
#include <atomic>
#include <esp_http_server.h>
#include <esp_netif.h>
#include <mutex>

#include "LiftController.h"

class EthernetOta {
 public:
  explicit EthernetOta(const char *moduleId) : moduleId_(moduleId) {}
  void service(esp_netif_t *ethernet, bool hasLink, bool panelReady);
  bool suspendController(LiftController &controller, uint32_t now);
  void recordDiagnostics(const LiftController &controller, bool hasIp, bool clockReady,
                         IPAddress ip, IPAddress gateway, int64_t utc, uint32_t now);

 private:
  enum class State : uint8_t { Idle, Requested, Preparing, Approved, Rejected, Restart };

  struct DiagnosticSnapshot {
    LiftController::Diagnostics mqtt;
    uint32_t ip = 0;
    uint32_t gateway = 0;
    int64_t utc = 0;
    uint32_t uptimeMs = 0;
    bool clockReady = false;
  };

  void start(esp_netif_t *ethernet);
  bool acquireMaintenance();
  static esp_err_t getFirmware(httpd_req_t *request);
  static esp_err_t getDiagnostics(httpd_req_t *request);
  static esp_err_t postFirmware(httpd_req_t *request);
  esp_err_t upload(httpd_req_t *request);

  const char *moduleId_;
  httpd_handle_t server_ = nullptr;
  std::atomic<State> state_{State::Idle};
  uint32_t nextStartAt_ = 0;
  uint32_t rebootAt_ = 0;
  std::mutex diagnosticMutex_;
  DiagnosticSnapshot diagnostic_;
  uint32_t lastDiagnosticAt_ = 0;
};
