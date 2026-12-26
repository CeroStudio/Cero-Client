// Requests to the servers. They wait for the answer: never on the main thread.
#pragma once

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
Reply upload(const std::string& url, const std::string& token, const std::string& name, const std::string& png);

} // namespace net
