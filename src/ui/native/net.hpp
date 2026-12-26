// Requests to the servers. They wait for the answer: never on the main thread.
#pragma once

#include <string>

namespace net {

inline const std::string kApi = "http://www.arcadiafr.fr:3134";
//inline const std::string kApi = "http://localhost:3134"; // <-- to test with a local server

struct Reply {
    long status = 0; // 0: no answer
    std::string body;

    bool ok() const { return status >= 200 && status < 300; }
};

// The token is only for our server.
Reply request(const char* method, const std::string& url, const std::string& token = "", const std::string& json = "");
Reply upload(const std::string& url, const std::string& token, const std::string& name, const std::string& png);

} // namespace net
