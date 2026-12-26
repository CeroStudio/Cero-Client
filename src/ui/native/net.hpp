// Requests to the servers. They wait for the answer: never on the main thread.
#pragma once

#include <functional>
#include <string>

namespace net {

// CERO_API=http://localhost:3134 uses a local server. Any other address is refused: it would receive the token.
std::string api_address();
inline const std::string kApi = api_address();

struct Reply {
    long status = 0; // 0: no answer
    std::string body;

    bool ok() const { return status >= 200 && status < 300; }
};

// The token is only for our server.
Reply request(const char* method, const std::string& url, const std::string& token = "", const std::string& json = "");
// For the big files: only stops when nothing arrives anymore.
Reply download(const std::string& url, const std::string& token, size_t limit);
// The progress goes from 0 to 1. Returning false stops the upload.
Reply upload(const std::string& url, const std::string& token, const std::string& name, const std::string& content,
             const std::string& mime = "image/png", const std::function<bool(double)>& progress = nullptr);

// For an address.
std::string escaped(const std::string& text);

} // namespace net
