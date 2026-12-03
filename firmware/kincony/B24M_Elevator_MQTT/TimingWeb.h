#pragma once

#include <Arduino.h>
#include <Preferences.h>
#include <WebServer.h>
#include <atomic>
#include <memory>
#include <mutex>

class TimingWeb {
public:
  struct Durations {
    uint32_t onMs;
    uint32_t offMs;
  };

  explicit TimingWeb(const char* password);

  // Load settings and start the HTTP worker if a password is configured.
  bool begin();
  // HTTP is serviced exclusively by the worker created by begin().
  void handleClient();

  Durations snapshot() const;
  bool saveDurations(uint32_t onMs, uint32_t offMs);
  uint32_t onMs() const { return snapshot().onMs; }
  uint32_t offMs() const { return snapshot().offMs; }

private:
  bool authenticate();
  void handleSave();
  void sendPage(int status, const char* message);

  const char* password_;
  std::mutex settingsMutex_;
  Preferences preferences_;
  bool settingsReady_ = false;
  std::atomic<uint32_t> packedTimings_;
  TaskHandle_t worker_ = nullptr;
  IPAddress address_;
  std::unique_ptr<WebServer> server_;
  char formToken_[33] = {};
};
