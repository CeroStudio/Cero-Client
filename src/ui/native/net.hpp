// Requests to the servers. They wait for the answer: never on the main thread.
#pragma once

#include <functional>
#include <string>

namespace net {

// The variable of the environment replaces an address, for the tests: CERO_API=http://localhost:3134.
// Only by one of this computer: it would receive the token.
std::string address(const char* variable, const char* real);
inline const std::string kApi = address("CERO_API", "https://www.arcadiafr.fr:3134");
inline const std::string kMojang = address("CERO_MOJANG", "https://api.minecraftservices.com");
inline const std::string kTextures = address("CERO_TEXTURES", "https://textures.minecraft.net");
inline const std::string kLaby = address("CERO_LABY", "https://laby.net"); // remembers the skins of the players

struct Reply {
    long status = 0; // 0: no answer
    std::string body;

    bool ok() const { return status >= 200 && status < 300; }
};

// The token is only for our server and the one of Mojang.
Reply request(const char* method, const std::string& url, const std::string& token = "", const std::string& json = "");
// For the big files: only stops when nothing arrives anymore.
Reply download(const std::string& url, const std::string& token, size_t limit);
// The progress goes from 0 to 1. Returning false stops the upload.
Reply upload(const std::string& url, const std::string& token, const std::string& name, const std::string& content,
             const std::string& mime = "image/png", const std::function<bool(double)>& progress = nullptr);

// For an address.
std::string escaped(const std::string& text);

} // namespace net
