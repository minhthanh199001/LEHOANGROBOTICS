#pragma once

#include <stddef.h>
#include <stdint.h>
#include <string.h>

struct RfidFrame {
  uint16_t type;
  uint64_t cardNumber;
};

class RfidFrameParser {
 public:
  bool push(uint8_t byte, RfidFrame &frame) {
    if (used_ == 0 && byte != kHeader) return false;

    bytes_[used_++] = byte;
    if (used_ < kFrameSize) return false;

    if (decode(frame)) {
      used_ = 0;
      return true;
    }

    // A later 0xAA can start the next frame if a byte was lost or inserted.
    // Search only after validation, since 0xAA is also legal within a valid frame.
    size_t next = 1;
    while (next < kFrameSize && bytes_[next] != kHeader) ++next;
    used_ = kFrameSize - next;
    if (used_ != 0) memmove(bytes_, bytes_ + next, used_);
    return false;
  }

 private:
  static constexpr size_t kFrameSize = 10;
  static constexpr uint8_t kHeader = 0xAA;
  static constexpr uint8_t kTrailer = 0xDD;
  static constexpr uint16_t kMaxType = 0x03FF;
  static constexpr uint64_t kMaxCardNumber = 0x3FFFFFFFFFULL;

  uint8_t bytes_[kFrameSize]{};
  size_t used_ = 0;

  bool decode(RfidFrame &frame) const {
    if (bytes_[9] != kTrailer) return false;

    uint8_t checksum = 0;
    for (size_t i = 0; i < 8; ++i) {
      checksum = static_cast<uint8_t>(checksum + bytes_[i]);
    }
    if (checksum != bytes_[8]) return false;

    const uint16_t type = (static_cast<uint16_t>(bytes_[1]) << 8) | bytes_[2];
    uint64_t cardNumber = 0;
    for (size_t i = 3; i < 8; ++i) {
      cardNumber = (cardNumber << 8) | bytes_[i];
    }
    if (type > kMaxType || cardNumber > kMaxCardNumber) return false;

    frame = {type, cardNumber};
    return true;
  }
};
