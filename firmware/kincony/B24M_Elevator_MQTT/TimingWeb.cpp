#include "TimingWeb.h"

#include <ETH.h>
#include <esp_random.h>
#include <new>

namespace {
constexpr char kSettingsNamespace[] = "b24m-time";
constexpr char kSettingsKey[] = "durations";
constexpr char kWebUsername[] = "admin";
constexpr char kWebRealm[] = "B24M Timing";
constexpr uint32_t kDefaultOnMs = 1000;
constexpr uint32_t kDefaultOffMs = 5000;
constexpr uint32_t kMinOnMs = 100;
constexpr uint32_t kMaxOnMs = 5000;
constexpr uint32_t kMinOffMs = 500;
constexpr uint32_t kMaxOffMs = 60000;
static_assert(kMaxOnMs <= UINT16_MAX && kMaxOffMs <= UINT16_MAX);

constexpr char kPage[] = R"HTML(<!doctype html>
<html lang="vi">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Cài đặt thời gian B24M</title>
<style>
body{font:1rem system-ui,sans-serif;max-width:32rem;padding:1rem;margin:1.5rem auto;color:#162338}
label{display:block;margin:1.2rem 0 .35rem;font-weight:600}
input,button{font:inherit;padding:.5rem .65rem}
small{display:block;margin:.3rem 0;color:#45566a}
button{margin-top:1.3rem}
</style>
</head>
<body>
<h1>Cài đặt thời gian B24M</h1>
<p role="status">%s</p>
<form method="post" action="/">
<input type="hidden" name="token" value="%s">
<label for="onMs">Thời gian bật đầu ra (ms)</label>
<input id="onMs" name="onMs" type="number" step="1" min="%u" max="%u" value="%u" required>
<small>Từ %u đến %u ms</small>
<label for="offMs">Thời gian nghỉ giữa các lần bật (ms)</label>
<input id="offMs" name="offMs" type="number" step="1" min="%u" max="%u" value="%u" required>
<small>Từ %u đến %u ms</small>
<button type="submit">Lưu cài đặt</button>
</form>
</body>
</html>)HTML";

constexpr uint32_t packTimings(uint32_t onMs, uint32_t offMs) {
  return (onMs << 16) | offMs;
}

bool validTimings(uint32_t onMs, uint32_t offMs) {
  return onMs >= kMinOnMs && onMs <= kMaxOnMs &&
         offMs >= kMinOffMs && offMs <= kMaxOffMs;
}

bool parseMillis(const String& text, uint32_t& value) {
  // The permitted timings fit in at most five decimal digits.
  if (text.isEmpty() || text.length() > 5) {
    return false;
  }

  value = 0;
  for (size_t index = 0; index < text.length(); ++index) {
    const char digit = text[index];
    if (digit < '0' || digit > '9') {
      return false;
    }
    value = value * 10 + static_cast<uint32_t>(digit - '0');
  }
  return true;
}
}  // namespace

TimingWeb::TimingWeb(const char* password)
    : password_(password), packedTimings_(packTimings(kDefaultOnMs, kDefaultOffMs)) {}

TimingWeb::Durations TimingWeb::snapshot() const {
  const uint32_t packed = packedTimings_.load(std::memory_order_relaxed);
  return {packed >> 16, packed & UINT16_MAX};
}

bool TimingWeb::saveDurations(uint32_t onMs, uint32_t offMs) {
  if (!validTimings(onMs, offMs)) return false;

  const std::lock_guard<std::mutex> lock(settingsMutex_);
  if (!settingsReady_) return false;

  const uint32_t packed = packTimings(onMs, offMs);
  if (packed == packedTimings_.load(std::memory_order_relaxed)) return true;
  // Persist the pair together before publishing it to the panel worker.
  if (preferences_.putUInt(kSettingsKey, packed) != sizeof(packed)) return false;

  packedTimings_.store(packed, std::memory_order_relaxed);
  return true;
}

bool TimingWeb::begin() {
  const std::lock_guard<std::mutex> lock(settingsMutex_);
  if (settingsReady_) {
    return true;
  }

  settingsReady_ = preferences_.begin(kSettingsNamespace);
  if (!settingsReady_) {
    return false;
  }

  const uint32_t stored = preferences_.getUInt(kSettingsKey, packTimings(kDefaultOnMs, kDefaultOffMs));
  if (validTimings(stored >> 16, stored & UINT16_MAX)) {
    packedTimings_.store(stored, std::memory_order_relaxed);
  }
  if (password_ && password_[0]) {
    const auto runWeb = [](void* arg) {
      auto* web = static_cast<TimingWeb*>(arg);
      for (;;) {
        web->handleClient();
        vTaskDelay(pdMS_TO_TICKS(10));
      }
    };
    if (xTaskCreate(runWeb, "b24m-timing", 8192, this, tskIDLE_PRIORITY + 1, &worker_) != pdPASS) {
      preferences_.end();
      settingsReady_ = false;
      return false;
    }
  }
  return true;
}

void TimingWeb::handleClient() {
  if (xTaskGetCurrentTaskHandle() != worker_) {
    return;
  }

  const IPAddress address = ETH.linkUp() && ETH.hasIP() ? ETH.localIP() : IPAddress();
  if (address != address_) {
    server_.reset();
    address_ = address;
  }
  if (address == IPAddress()) {
    return;
  }

  if (!server_) {
    server_.reset(new (std::nothrow) WebServer(address, 80));
    if (!server_) {
      return;
    }
    uint32_t token[4];
    esp_fill_random(token, sizeof(token));
    snprintf(formToken_, sizeof(formToken_), "%08lx%08lx%08lx%08lx",
             static_cast<unsigned long>(token[0]), static_cast<unsigned long>(token[1]),
             static_cast<unsigned long>(token[2]), static_cast<unsigned long>(token[3]));

    server_->on("/", HTTP_GET, [this]() {
      if (authenticate()) {
        sendPage(200, "Cài đặt áp dụng từ lần bật đầu ra tiếp theo.");
      }
    });
    server_->on("/", HTTP_POST, [this]() {
      if (authenticate()) {
        handleSave();
      }
    });
    server_->begin();
  }

  server_->handleClient();
}

bool TimingWeb::authenticate() {
  server_->sendHeader("Cache-Control", "no-store");
  const String auth = server_->header("Authorization");
  if (auth.startsWith("Digest ") && server_->authenticate(kWebUsername, password_)) {
    return true;
  }
  server_->requestAuthentication(DIGEST_AUTH, kWebRealm, "Can dang nhap de cai dat B24M.");
  return false;
}

void TimingWeb::handleSave() {
  if (server_->arg("token") != formToken_) {
    sendPage(403, "Phiên cài đặt đã hết hạn. Tải lại trang rồi thử lại.");
    return;
  }

  uint32_t newOn;
  uint32_t newOff;
  if (!parseMillis(server_->arg("onMs"), newOn) || !parseMillis(server_->arg("offMs"), newOff) ||
      !validTimings(newOn, newOff)) {
    sendPage(400, "Nhập thời gian theo đơn vị ms và trong khoảng cho phép.");
    return;
  }

  if (!saveDurations(newOn, newOff)) {
    sendPage(500, "Lỗi lưu cài đặt. Các giá trị trước vẫn đang được sử dụng.");
    return;
  }
  sendPage(200, "Đã lưu. Cài đặt áp dụng từ lần bật đầu ra tiếp theo.");
}

void TimingWeb::sendPage(int status, const char* message) {
  const Durations timings = snapshot();
  char page[sizeof(kPage) + 256];
  snprintf(page, sizeof(page), kPage, message, formToken_,
           static_cast<unsigned>(kMinOnMs), static_cast<unsigned>(kMaxOnMs), static_cast<unsigned>(timings.onMs),
           static_cast<unsigned>(kMinOnMs), static_cast<unsigned>(kMaxOnMs),
           static_cast<unsigned>(kMinOffMs), static_cast<unsigned>(kMaxOffMs), static_cast<unsigned>(timings.offMs),
           static_cast<unsigned>(kMinOffMs), static_cast<unsigned>(kMaxOffMs));
  server_->sendHeader("X-Frame-Options", "DENY");
  server_->send(status, "text/html; charset=utf-8", page);
}
