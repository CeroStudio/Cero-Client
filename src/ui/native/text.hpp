// Small tools for the texts shown to the player.
#pragma once

#include "../../../husk/include/husk.hpp"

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
