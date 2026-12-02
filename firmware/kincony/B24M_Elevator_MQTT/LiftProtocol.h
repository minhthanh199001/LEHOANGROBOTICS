#pragma once

#include <cJSON.h>
#include <esp_random.h>
#include <sys/time.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

namespace LiftProtocol {

inline const cJSON *field(const cJSON *object, const char *key) {
  return cJSON_GetObjectItemCaseSensitive(object, key);
}

inline const char *string(const cJSON *object, const char *key) {
  return cJSON_GetStringValue(field(object, key));
}

inline bool same(const char *a, const char *b) {
  return a && b && strcmp(a, b) == 0;
}

template <size_t Size>
void copy(char (&out)[Size], const char *value) {
  snprintf(out, Size, "%s", value ? value : "");
}

inline bool identifier(const char *value) {
  if (!value || !value[0]) return false;
  for (size_t pos = 0; value[pos]; ++pos) {
    const char ch = value[pos];
    const bool alnum = (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9');
    if (pos >= 64 || (!alnum && (pos == 0 || (ch != '_' && ch != '-')))) return false;
  }
  return true;
}

inline bool uuid(const char *value) {
  if (!value || strlen(value) != 36) return false;
  for (size_t i = 0; i < 36; ++i) {
    const char ch = value[i];
    const bool dash = i == 8 || i == 13 || i == 18 || i == 23;
    const bool hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f');
    if (dash ? ch != '-' : !hex) return false;
  }
  return true;
}

inline void newUuid(char (&out)[37]) {
  uint8_t bytes[16];
  esp_fill_random(bytes, sizeof(bytes));
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  snprintf(out, sizeof(out), "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
           bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
           bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15]);
}

inline int64_t utcMs() {
  timeval now{};
  gettimeofday(&now, nullptr);
  return static_cast<int64_t>(now.tv_sec) * 1000 + now.tv_usec / 1000;
}

inline void formatTime(int64_t ms, char (&out)[25]) {
  const time_t seconds = ms / 1000;
  tm value{};
  gmtime_r(&seconds, &value);
  char base[20];
  strftime(base, sizeof(base), "%Y-%m-%dT%H:%M:%S", &value);
  snprintf(out, sizeof(out), "%s.%03uZ", base, static_cast<unsigned>(ms % 1000));
}

inline int64_t parseTime(const char *text) {
  if (!text || strlen(text) < 20) return 0;
  tm value{};
  const char *tail = strptime(text, "%Y-%m-%dT%H:%M:%S", &value);
  if (tail != text + 19 || value.tm_year < 120) return 0;
  int fraction = 0;
  if (*tail == '.') {
    ++tail;
    int digits = 0;
    while (*tail >= '0' && *tail <= '9' && digits < 9) {
      if (digits < 3) fraction = fraction * 10 + *tail - '0';
      ++digits;
      ++tail;
    }
    if (!digits) return 0;
    for (; digits < 3; ++digits) fraction *= 10;
  }
  if (tail[0] != 'Z' || tail[1] != '\0') return 0;
  // Convert UTC directly so parsing is independent of the device timezone.
  static const int daysBeforeMonth[] = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
  if (value.tm_mon < 0 || value.tm_mon > 11) return 0;
  const int year = value.tm_year + 1900;
  const int prior = year - 1;
  const int leapDays = prior / 4 - prior / 100 + prior / 400 - (1969 / 4 - 1969 / 100 + 1969 / 400);
  const bool leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
  const int64_t days = 365LL * (year - 1970) + leapDays + daysBeforeMonth[value.tm_mon] +
                       (leap && value.tm_mon > 1) + value.tm_mday - 1;
  const int64_t seconds = days * 86400 + value.tm_hour * 3600 + value.tm_min * 60 + value.tm_sec;
  char roundTrip[25];
  formatTime(seconds * 1000, roundTrip);
  if (strncmp(roundTrip, text, 19) != 0) return 0;
  return seconds * 1000 + fraction;
}

inline bool fresh(int64_t created, int64_t now, int64_t maxAge) {
  return created > 0 && now - created <= maxAge && created - now <= 2000;
}

inline uint8_t floorNumber(const cJSON *object, const char *key) {
  const char *value = string(object, key);
  if (!value || value[0] < '1' || value[0] > '9') return 0;
  uint8_t number = value[0] - '0';
  if (!value[1]) return number;
  if (value[1] < '0' || value[1] > '9' || value[2]) return 0;
  number = number * 10 + value[1] - '0';
  return number <= 23 ? number : 0;
}

inline void putFloor(cJSON *object, const char *key, uint8_t floor) {
  if (floor == 0) {
    cJSON_AddNullToObject(object, key);
  } else {
    char value[4];
    snprintf(value, sizeof(value), "%u", floor);
    cJSON_AddStringToObject(object, key, value);
  }
}

inline void putOptional(cJSON *object, const char *key, const char *value) {
  if (value && value[0]) cJSON_AddStringToObject(object, key, value);
  else cJSON_AddNullToObject(object, key);
}

inline bool objectWithUniqueKeys(const cJSON *object) {
  if (!cJSON_IsObject(object)) return false;
  for (const cJSON *a = object->child; a; a = a->next) {
    for (const cJSON *b = a->next; b; b = b->next) {
      if (same(a->string, b->string)) return false;
    }
  }
  return true;
}

inline bool boundedJson(const char *payload) {
  unsigned depth = 0;
  bool quoted = false;
  for (const char *ch = payload; *ch; ++ch) {
    if (quoted && *ch == '\\') {
      if (!ch[1] || strncmp(ch + 1, "u0000", 5) == 0) return false;
      ++ch;
    } else if (*ch == '"') {
      quoted = !quoted;
    } else if (!quoted && (*ch == '{' || *ch == '[')) {
      if (++depth > 8) return false;
    } else if (!quoted && (*ch == '}' || *ch == ']')) {
      if (!depth) return false;
      --depth;
    }
  }
  return !quoted && depth == 0;
}

}  // namespace LiftProtocol
