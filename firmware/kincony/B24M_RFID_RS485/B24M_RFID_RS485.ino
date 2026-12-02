#include <Arduino.h>
#include <HWCDC.h>

#include "RfidFrameParser.h"

#if !ARDUINO_USB_MODE
#error Select Hardware CDC and JTAG in Tools > USB Mode for the B24M USB-C port.
#endif

#if ARDUINO_USB_CDC_ON_BOOT
HWCDC &usbConsole = HWCDCSerial;
#else
HWCDC usbConsole;
#endif

constexpr int kRs485Rx = 38;
constexpr int kRs485Tx = 39;
constexpr unsigned long kRfidBaud = 115200;

RfidFrameParser rfidParser;

void setup() {
  Serial1.setRxBufferSize(1024);
  // The B24M handles RS485 direction in hardware. UART TX remains idle.
  Serial1.begin(kRfidBaud, SERIAL_8N1, kRs485Rx, kRs485Tx);

  usbConsole.setTxBufferSize(512);
  usbConsole.begin(115200);
  // Drop queued log output rather than stalling RS485 reception if USB stops reading.
  usbConsole.setTxTimeoutMs(0);
  if (Serial1) {
    usbConsole.println("B24M RFID | Listening on RS485 at 115200 8N1 (RX only)");
  } else {
    usbConsole.println("ERR: RS485 UART initialization failed.");
  }
}

void loop() {
  RfidFrame frame{};
  for (int byte = Serial1.read(); byte >= 0; byte = Serial1.read()) {
    if (rfidParser.push(static_cast<uint8_t>(byte), frame)) {
      const auto cardNumber = static_cast<unsigned long long>(frame.cardNumber);
      usbConsole.printf("RFID TYPE=0x%04X CARD=0x%010llX DEC=%llu\n",
                        static_cast<unsigned int>(frame.type), cardNumber, cardNumber);
    }
  }
  delay(1);
}
