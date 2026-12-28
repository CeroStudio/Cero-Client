// Small tools for the texts shown to the player.
#pragma once

#include "../../../husk/include/husk.hpp"

#include <cmath>
#include <ctime>
#include <string>

inline std::string trimmed(const std::string& text) {
    const size_t begin = text.find_first_not_of(" \t\r\n");
    return begin == std::string::npos ? "" : text.substr(begin, text.find_last_not_of(" \t\r\n") - begin + 1);
}

inline std::string filled(std::string text, const std::string& name, const std::string& value) {
    const size_t place = text.find(name);
    return place == std::string::npos ? text : text.replace(place, name.size(), value);
}

// The C code keeps 127 bytes of the names.
inline std::string shortened(std::string name) {
    constexpr size_t kMaxName = 120;
    if (name.size() <= kMaxName) return name;
    size_t end = kMaxName;
    while (end > 0 && (static_cast<unsigned char>(name[end]) & 0xC0) == 0x80) --end; // not in the middle of a letter
    return name.substr(0, end);
}

inline std::tm local_time(std::time_t time) {
    std::tm out = {};
#ifdef _WIN32
    localtime_s(&out, &time);
#else
    localtime_r(&time, &out);
#endif
    return out;
}

inline std::string written(const std::tm& time, const char* format) {
    char out[32];
    return std::string(out, std::strftime(out, sizeof(out), format, &time));
}

// Day in the order of the language.
inline std::string written_date(const husk::Window& ui, const std::tm& time) {
    std::string date = filled(ui.tr("chat.date"), "{day}", written(time, "%d"));
    date = filled(date, "{month}", written(time, "%m"));
    return filled(date, "{year}", written(time, "%Y"));
}

inline std::string written_memory(const husk::Window& ui, long mb) {
    if (mb < 1024) return filled(ui.tr("instances.sizeMb"), "{size}", std::to_string(mb));
    const long tenths = std::lround(static_cast<double>(mb) * 10 / 1024);
    std::string size = std::to_string(tenths / 10);
    if (tenths % 10) size += ui.tr("instances.decimal") + std::to_string(tenths % 10);
    return filled(ui.tr("instances.sizeGb"), "{size}", size);
}

// "3 h 12 min".
inline std::string written_duration(const husk::Window& ui, long seconds) {
    const long minutes = seconds / 60;
    if (minutes < 60) return filled(ui.tr("time.minutes"), "{m}", seconds > 0 && minutes == 0 ? "< 1" : std::to_string(minutes));
    const std::string hours = std::to_string(minutes / 60);
    if (minutes % 60 == 0) return filled(ui.tr("time.hours"), "{h}", hours);
    return filled(filled(ui.tr("time.hoursMinutes"), "{h}", hours), "{m}", std::to_string(minutes % 60));
}
