#include <Arduino.h>
#include <ETH.h>
#include <HWCDC.h>
#include <SPI.h>

#include "EthernetOta.h"
#include "LiftController.h"
#include "RfidFrameParser.h"
#include "TimingWeb.h"

// Installer settings. Use a unique device identity and broker account per B24M.
constexpr char kModuleId[] = "b24m-01";
constexpr char kStoreId[] = "hn-01";
constexpr char kElevatorId[] = "lift-01";
constexpr char kBrokerUri[] = "wss://171.224.241.25:6060/mqtt";
constexpr char kBrokerUser[] = "";
constexpr char kBrokerPassword[] = "";
constexpr char kBrokerCaPem[] = "";  // Empty uses the ESP32 trust bundle.
constexpr char kTimeServer[] = "time.cloudflare.com";
constexpr char kTimingWebPassword[] = "";

// Set only after the elevator provider identifies the six feedback contacts.
// Order: stopped, door open, door closed, threshold clear, cabin clear, permit.
constexpr LiftInputs kInputs{0, 0, 0, 0, 0, 0};
constexpr bool kEnablePhysicalOutputs = false;
constexpr bool kEnableManualFloorButtons = false;
static_assert(!kEnablePhysicalOutputs || hasCompleteLiftInputMap(kInputs),
              "Assign six distinct DI channels (1-24, excluding DI8) before enabling elevator outputs.");
static_assert(!(kEnablePhysicalOutputs && kEnableManualFloorButtons),
              "Select either automatic elevator control or manual floor buttons.");
constexpr uint32_t kArrivalTimeoutMs = 120000;
constexpr uint32_t kBoardingTimeoutMs = 30000;

#if !ARDUINO_USB_MODE
#error Select Hardware CDC and JTAG in Tools > USB Mode for B24M.
#endif

#if ARDUINO_USB_CDC_ON_BOOT
HWCDC &usbConsole = HWCDCSerial;
#else
HWCDC usbConsole;
#endif

const LiftConfig liftConfig{kModuleId, kStoreId, kElevatorId, kBrokerUri, kBrokerUser, kBrokerPassword,
                            kBrokerCaPem, kEnablePhysicalOutputs, kArrivalTimeoutMs, kBoardingTimeoutMs};
LiftPanel panel(kInputs, kEnablePhysicalOutputs, false, kEnableManualFloorButtons);
TimingWeb timingWeb(kTimingWebPassword);
LiftController controller(liftConfig, panel, usbConsole, &timingWeb);
RfidFrameParser rfid;
EthernetOta ethernetOta(kModuleId);
bool panelStarted = false;

void panelWorker(void *) {
  for (;;) {
    const TimingWeb::Durations timing = timingWeb.snapshot();
    panel.tick(millis(), timing.onMs, timing.offMs);
    vTaskDelay(pdMS_TO_TICKS(5));
  }
}

void readRfid() {
  static uint64_t lastTag = UINT64_MAX;
  RfidFrame frame{};
  for (uint8_t count = 0; count < 64; ++count) {
    const int incoming = Serial1.read();
    if (incoming < 0) return;
    if (rfid.push(static_cast<uint8_t>(incoming), frame)) {
      controller.observeFloor(frame.cardNumber, millis());
      if (frame.cardNumber != lastTag) {
        lastTag = frame.cardNumber;
        usbConsole.printf("RFID DEC=%llu\n", static_cast<unsigned long long>(lastTag));
      }
    }
  }
}

void readLocalConsole() {
  static char command[16];
  static size_t used = 0;
  for (uint8_t count = 0; count < sizeof(command); ++count) {
    const int incoming = usbConsole.read();
    if (incoming < 0) return;
    if (incoming == '\r' || incoming == '\n') {
      if (used == 7 && memcmp(command, "recover", 7) == 0) controller.locallyClearRecovery();
      used = 0;
    } else if (used < sizeof(command)) {
      command[used++] = static_cast<char>(incoming);
    }
  }
}

void setup() {
  usbConsole.setTxBufferSize(512);
  usbConsole.begin(115200);
  usbConsole.setTxTimeoutMs(0);
  panelStarted = panel.begin();
  if (!panelStarted) usbConsole.println("ERR panel I2C; requests disabled.");
  if (!timingWeb.begin()) usbConsole.println("ERR timing web or storage.");
  if (xTaskCreate(panelWorker, "lift-panel", 4096, nullptr, 3, nullptr) != pdPASS) {
    panelStarted = false;
    panel.release();
    usbConsole.println("ERR panel worker; requests disabled.");
  }

  Serial1.setRxBufferSize(1024);
  Serial1.begin(115200, SERIAL_8N1, 38, 39);
  controller.begin();

  SPI.begin(1, 41, 2);
  if (!ETH.begin(ETH_PHY_W5500, 1, 42, 43, 44, SPI)) usbConsole.println("ERR Ethernet W5500.");
  if (kEnableManualFloorButtons) usbConsole.println("Manual cabin floor buttons enabled (DO1-DO23).");
  else if (!kEnablePhysicalOutputs) usbConsole.println("Telemetry mode; physical requests disabled.");
}

void loop() {
  static IPAddress previousIp;
  static IPAddress previousGateway;
  const bool hasIp = ETH.linkUp() && ETH.hasIP();
  const IPAddress ip = hasIp ? ETH.localIP() : IPAddress();
  const IPAddress gateway = hasIp ? ETH.gatewayIP() : IPAddress();
  const bool addressChanged = ip != previousIp || gateway != previousGateway;
  const bool routeChanged = hasIp && addressChanged && previousIp != IPAddress();
  if (hasIp && addressChanged) {
    ETH.setDefault();
    configTime(0, 0, kTimeServer, "time.google.com", "pool.ntp.org");
    usbConsole.print("Ethernet IP ");
    usbConsole.println(ip);
  }
  previousIp = ip;
  previousGateway = gateway;
  readRfid();
  ethernetOta.service(ETH.netif(), hasIp, panelStarted && panel.healthy());
  if (!ethernetOta.suspendController(controller, millis())) {
    readLocalConsole();
    const time_t utc = time(nullptr);
    const bool clockReady = utc >= 1704067200;
    controller.tick(millis(), hasIp && !routeChanged, clockReady);
    ethernetOta.recordDiagnostics(controller, hasIp, clockReady, ip, gateway, utc, millis());
  }
  delay(1);
}
