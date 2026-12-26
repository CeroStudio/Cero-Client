#ifdef _WIN32
#include <winsock2.h> // before windows.h, for curl
#endif

#include "net.hpp"

#include <curl/curl.h>
#include <cstdlib>
#include <memory>

extern "C" {
#include "../../../include/net/ca_bundle.h"
}

namespace net {
namespace {

constexpr size_t kMaxBody = 8 * 1024 * 1024;

size_t receive(char* data, size_t size, size_t count, void* target) {
    auto* body = static_cast<std::string*>(target);
    if (body->size() + size * count > kMaxBody) return 0;
    body->append(data, size * count);
    return size * count;
}

// One per thread, to use the same connection again.
CURL* handle() {
    struct Close {
        void operator()(CURL* curl) const { curl_easy_cleanup(curl); }
    };
    thread_local std::unique_ptr<CURL, Close> curl(curl_easy_init());
    if (curl) curl_easy_reset(curl.get());
    return curl.get();
}

Reply perform(CURL* curl, const char* method, const std::string& url, const std::string& token, curl_slist* headers) {
    Reply reply;
    if (!token.empty()) headers = curl_slist_append(headers, ("Authorization: Bearer " + token).c_str());
    if (const char* ca = ca_bundle_path()) curl_easy_setopt(curl, CURLOPT_CAINFO, ca);
    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_CUSTOMREQUEST, method);
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_USERAGENT, "CeroClient");
    curl_easy_setopt(curl, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT, 5L);
    curl_easy_setopt(curl, CURLOPT_TIMEOUT, 30L);
    // A redirection must not take the token somewhere else.
    curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, token.empty() ? 1L : 0L);
    curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, receive);
    curl_easy_setopt(curl, CURLOPT_WRITEDATA, &reply.body);
    if (curl_easy_perform(curl) == CURLE_OK) curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &reply.status);
    curl_slist_free_all(headers);
    return reply;
}

} // namespace

std::string api_address() {
    const std::string local = getenv("CERO_API") ? getenv("CERO_API") : "";
    for (const std::string start : {"http://localhost:", "http://127.0.0.1:"}) {
        if (local.size() > start.size() && local.rfind(start, 0) == 0 &&
            local.find_first_not_of("0123456789", start.size()) == std::string::npos) return local;
    }
    return "http://www.arcadiafr.fr:3134";
}

Reply request(const char* method, const std::string& url, const std::string& token, const std::string& json) {
    CURL* curl = handle();
    if (!curl) return {};
    curl_slist* headers = nullptr;
    if (!json.empty()) {
        headers = curl_slist_append(headers, "Content-Type: application/json");
        curl_easy_setopt(curl, CURLOPT_POSTFIELDS, json.c_str());
    }
    return perform(curl, method, url, token, headers);
}

Reply upload(const std::string& url, const std::string& token, const std::string& name, const std::string& png) {
    CURL* curl = handle();
    if (!curl) return {};
    curl_mime* form = curl_mime_init(curl);
    curl_mimepart* part = curl_mime_addpart(form);
    curl_mime_name(part, "file");
    curl_mime_filename(part, name.c_str());
    curl_mime_type(part, "image/png");
    curl_mime_data(part, png.data(), png.size());
    curl_easy_setopt(curl, CURLOPT_MIMEPOST, form);
    Reply reply = perform(curl, "POST", url, token, nullptr);
    curl_mime_free(form);
    return reply;
}

} // namespace net
