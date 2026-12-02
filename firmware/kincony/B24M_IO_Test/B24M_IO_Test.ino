#include <Arduino.h>
#include <HWCDC.h>
#include <Wire.h>
#include <stdlib.h>
#include <string.h>

#if !ARDUINO_USB_MODE
#error Select Hardware CDC and JTAG in Tools > USB Mode for the B24M USB-C port.
#endif

// The Arduino Serial alias points at UART0 when USB CDC On Boot is disabled.
#if ARDUINO_USB_CDC_ON_BOOT
HWCDC &console = HWCDCSerial;
#else
HWCDC console;
#endif

constexpr uint8_t kSda = 8;
constexpr uint8_t kScl = 18;
constexpr uint8_t kInputAddress = 0x22;   // DI1–16
constexpr uint8_t kSharedAddress = 0x25;  // DI17–24 (low byte), DO1–8 (high byte)
constexpr uint8_t kOutputAddress = 0x24; // DO9–24
constexpr uint16_t kAllHigh = 0xFFFF;
constexpr uint8_t kChannelCount = 24;
constexpr uint32_t kInputPollMs = 20;
constexpr uint32_t kOffRetryMs = 500;
constexpr uint32_t kDefaultPulseMs = 500;
constexpr uint32_t kSweepGapMs = 100;

enum class Phase { Idle, Pulse, Gap };

bool busReady = false;
bool outputsReady = false;
bool sweeping = false;
Phase phase = Phase::Idle;
uint8_t channel = 0;
uint32_t pulseMs = kDefaultPulseMs;
uint32_t phaseStartedAt = 0;
uint32_t lastOffAttemptAt = 0;

bool inputsReleased = false;
bool inputsValid = false;
uint8_t inputErrorAddress = 0;
uint32_t lastInputPollAt = 0;
uint32_t stableInputs = 0;
uint32_t previousInputs = 0;

bool writePorts(uint8_t address, uint16_t ports) {
  Wire.beginTransmission(address);
  // PCF8575 transfers the low byte first.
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

bool writeOutput(uint8_t number, bool on) {
  const bool shared = number <= 8;
  const uint8_t bit = shared ? number + 7 : number - 9;
  const uint16_t ports = on ? static_cast<uint16_t>(kAllHigh ^ (1u << bit)) : kAllHigh;
  // The low byte at 0x25 always stays high to release DI17–24 for reading.
  return writePorts(shared ? kSharedAddress : kOutputAddress, ports);
}

bool stopOutputs() {
  phase = Phase::Idle;
  sweeping = false;
  channel = 0;
  lastOffAttemptAt = millis();
  if (!busReady) return false;

  const bool firstBankOff = writePorts(kSharedAddress, kAllHigh);
  const bool otherBanksOff = writePorts(kOutputAddress, kAllHigh);
  outputsReady = firstBankOff && otherBanksOff;
  return outputsReady;
}

void reportOutputFault() {
  const bool off = stopOutputs();
  console.println(off ? "ERR: DO write failed. All DO commanded OFF."
                     : "ERR: DO write failed. DO state unknown; retrying OFF.");
}

void startPulse(uint8_t number) {
  if (!writeOutput(number, true)) {
    reportOutputFault();
    return;
  }
  channel = number;
  phase = Phase::Pulse;
  phaseStartedAt = millis();
  console.printf("DO%02u ON for %lu ms\n", channel, static_cast<unsigned long>(pulseMs));
}

void serviceOutputs() {
  const uint32_t now = millis();
  if (!outputsReady) {
    if (busReady && now - lastOffAttemptAt >= kOffRetryMs && stopOutputs()) {
      console.println("DO recovered. All DO commanded OFF.");
    }
    return;
  }
  if (phase == Phase::Gap && now - phaseStartedAt >= kSweepGapMs) {
    startPulse(channel + 1);
    return;
  }
  if (phase != Phase::Pulse || now - phaseStartedAt < pulseMs) return;

  if (!writeOutput(channel, false)) {
    reportOutputFault();
    return;
  }
  console.printf("DO%02u OFF\n", channel);
  if (sweeping && channel < kChannelCount) {
    phase = Phase::Gap;
    phaseStartedAt = millis();
  } else {
    phase = Phase::Idle;
    if (sweeping) console.println("Sweep complete. All DO commanded OFF.");
    sweeping = false;
  }
}

void showInputs() {
  if (!inputsValid) {
    console.println("DI unavailable.");
    return;
  }
  console.println("DI (1=closed to GND, 0=open):");
  for (uint8_t first = 0; first < kChannelCount; first += 8) {
    console.printf("  %02u-%02u:", first + 1, first + 8);
    for (uint8_t bit = first; bit < first + 8; ++bit) {
      console.print(stableInputs & (1u << bit) ? " 1" : " 0");
    }
    console.println();
  }
}

void serviceInputs() {
  const uint32_t now = millis();
  if (!busReady || now - lastInputPollAt < kInputPollMs) return;
  lastInputPollAt = now;

  uint16_t first = 0;
  uint16_t shared = 0;
  uint8_t errorAddress = 0;
  if (!inputsReleased) inputsReleased = writePorts(kInputAddress, kAllHigh);
  if (!inputsReleased || !readPorts(kInputAddress, first)) {
    inputsReleased = false;
    errorAddress = kInputAddress;
  } else if (!readPorts(kSharedAddress, shared)) {
    errorAddress = kSharedAddress;
  }
  if (errorAddress != 0) {
    if (inputErrorAddress != errorAddress) console.printf("ERR: DI I2C 0x%02X\n", errorAddress);
    inputErrorAddress = errorAddress;
    inputsValid = false;
    return;
  }
  inputErrorAddress = 0;

  // Arrange DI1 at bit 0 through DI24 at bit 23, with 1 meaning active (LOW).
  const uint32_t openInputs = (first >> 8) | ((first & 0xFFu) << 8) | ((shared & 0xFFu) << 16);
  const uint32_t activeInputs = openInputs ^ 0xFFFFFFu;
  if (!inputsValid) {
    inputsValid = true;
    stableInputs = previousInputs = activeInputs;
    showInputs();
    return;
  }

  // Accept a changed bit after it has matched on two consecutive samples.
  const uint32_t changed = (activeInputs ^ stableInputs) & ~(activeInputs ^ previousInputs);
  previousInputs = activeInputs;
  stableInputs ^= changed;
  for (uint8_t bit = 0; bit < kChannelCount; ++bit) {
    const uint32_t mask = 1u << bit;
    if (changed & mask) console.printf("DI%02u %s\n", bit + 1, stableInputs & mask ? "ON" : "OFF");
  }
}

void showHelp() {
  console.println("help | status | pulse <1-24> [ms] | sweep [ms] | off");
  console.println("Pulse duration: 100-5000 ms, default 500 ms.");
}

bool parseNumber(const char *arg, unsigned long minimum, unsigned long maximum, unsigned long &value) {
  if (!arg || arg[0] < '0' || arg[0] > '9') return false;
  char *end = nullptr;
  value = strtoul(arg, &end, 10);
  return *end == '\0' && value >= minimum && value <= maximum;
}

void handleCommand(char *line) {
  char *rest = nullptr;
  const char *command = strtok_r(line, " \t", &rest);
  if (!command) return;
  const char *first = strtok_r(nullptr, " \t", &rest);
  const char *second = strtok_r(nullptr, " \t", &rest);
  const bool isPulse = strcmp(command, "pulse") == 0;
  const bool isSweep = strcmp(command, "sweep") == 0;

  if (!first && strcmp(command, "help") == 0) {
    showHelp();
  } else if (!first && strcmp(command, "status") == 0) {
    showInputs();
    if (!outputsReady) console.println("DO state unknown.");
    else if (phase == Phase::Pulse) console.printf("DO%02u commanded ON.\n", channel);
    else console.println("All DO commanded OFF.");
  } else if (!first && strcmp(command, "off") == 0) {
    console.println(stopOutputs() ? "All DO commanded OFF."
                                  : "ERR: DO state unknown; check I2C.");
  } else if (isPulse || isSweep) {
    unsigned long selected = 1;
    unsigned long duration = kDefaultPulseMs;
    const char *durationArg = isPulse ? second : first;
    if ((isPulse && !parseNumber(first, 1, kChannelCount, selected)) ||
        (isSweep && second) || strtok_r(nullptr, " \t", &rest) ||
        (durationArg && !parseNumber(durationArg, 100, 5000, duration))) {
      console.println("ERR: invalid parameters. Send help.");
    } else if (!outputsReady) {
      console.println("ERR: DO unavailable; check I2C.");
    } else if (phase != Phase::Idle) {
      console.println("ERR: test running. Send off to stop.");
    } else {
      sweeping = isSweep;
      pulseMs = duration;
      startPulse(selected);
    }
  } else {
    console.println("ERR: unknown command. Send help.");
  }
}

void serviceSerial() {
  static char line[48];
  static size_t used = 0;
  static bool discard = false;
  for (uint8_t count = 0; count < sizeof(line) && console.available() > 0; ++count) {
    const int ch = console.read();
    if (ch == '\r' || ch == '\n') {
      if (discard) console.println("ERR: invalid command line.");
      else if (used > 0) {
        line[used] = '\0';
        handleCommand(line);
      }
      used = 0;
      discard = false;
    } else if (!discard) {
      if (used == sizeof(line) - 1 || (ch != '\t' && (ch < ' ' || ch > '~'))) discard = true;
      else line[used++] = static_cast<char>(ch);
    }
  }
}

void setup() {
  busReady = Wire.begin(kSda, kScl, 100000);
  if (busReady) {
    Wire.setTimeOut(20);
    stopOutputs();
  }
  console.setTxBufferSize(512);
  console.begin(115200);
  // Keep USB logging from delaying a timed output shutoff if the host stops reading.
  console.setTxTimeoutMs(0);
  console.println("KinCony B24M | DI/DO test");
  if (!busReady) console.println("ERR: I2C initialization failed.");
  else if (!outputsReady) console.println("ERR: DO state unknown; retrying OFF.");
  else console.println("All DO commanded OFF.");
  showHelp();
}

void loop() {
  serviceOutputs();
  serviceInputs();
  serviceSerial();
  delay(1);
}
