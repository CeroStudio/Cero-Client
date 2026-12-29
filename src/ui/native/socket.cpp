#ifdef _WIN32
#include <winsock2.h> // before windows.h, for curl
#else
#include <poll.h>
#endif

#include "socket.hpp"
#include "net.hpp"

#include <curl/curl.h>
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <random>

extern "C" {
#include "../../../include/net/ca_bundle.h"
}

namespace net {
namespace {

constexpr size_t kMaxMessage = 1024 * 1024;
constexpr size_t kMaxHeaders = 16 * 1024;
constexpr int kHandshakeMs = 5000;
constexpr int kWriteMs = 30000; // a friend with a slow connection

std::string random_bytes(size_t count) {
    static thread_local std::random_device device;
    std::string bytes;
    while (bytes.size() < count) bytes += static_cast<char>(device() & 0xFF);
    return bytes;
}

} // namespace

std::string base64(const std::string& bytes) {
    const char* const letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    std::string text;
    for (size_t i = 0; i < bytes.size(); i += 3) {
        uint32_t group = 0;
        for (size_t j = 0; j < 3; ++j) group = group << 8 | (i + j < bytes.size() ? static_cast<uint8_t>(bytes[i + j]) : 0);
        for (size_t j = 0; j < 4; ++j) text += i + j <= bytes.size() ? letters[group >> (18 - 6 * j) & 63] : '=';
    }
    return text;
}

intptr_t Socket::handle() const {
    curl_socket_t socket = CURL_SOCKET_BAD;
    if (!curl_ || curl_easy_getinfo(curl_, CURLINFO_ACTIVESOCKET, &socket) != CURLE_OK || socket == CURL_SOCKET_BAD) return -1;
    return static_cast<intptr_t>(socket);
}

bool Socket::wait(bool to_write, int timeout_ms) {
    if (handle() < 0) return false;
    const auto socket = static_cast<curl_socket_t>(handle());
#ifdef _WIN32
    fd_set set;
    FD_ZERO(&set);
    FD_SET(socket, &set);
    timeval time = {timeout_ms / 1000, timeout_ms % 1000 * 1000};
    return select(0, to_write ? nullptr : &set, to_write ? &set : nullptr, nullptr, &time) > 0;
#else
    pollfd waited = {socket, static_cast<short>(to_write ? POLLOUT : POLLIN), 0};
    return poll(&waited, 1, timeout_ms) > 0;
#endif
}

bool Socket::open(const std::string& path, const std::string& token) {
    close();
    curl_ = curl_easy_init();
    if (!curl_) return false;
    if (const char* ca = ca_bundle_path()) curl_easy_setopt(curl_, CURLOPT_CAINFO, ca);
    curl_easy_setopt(curl_, CURLOPT_URL, kApi.c_str());
    curl_easy_setopt(curl_, CURLOPT_CONNECT_ONLY, 1L);
    curl_easy_setopt(curl_, CURLOPT_HTTPPROXYTUNNEL, 1L);
    curl_easy_setopt(curl_, CURLOPT_HTTP_VERSION, static_cast<long>(CURL_HTTP_VERSION_1_1));
    curl_easy_setopt(curl_, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(curl_, CURLOPT_CONNECTTIMEOUT, 5L);
    const std::string host = kApi.substr(kApi.find("://") + 3);
    const std::string request = "GET " + path + " HTTP/1.1\r\nHost: " + host +
        (token.empty() ? "" : "\r\nAuthorization: Bearer " + token) + "\r\nUser-Agent: CeroClient\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " +
        base64(random_bytes(16)) + "\r\n\r\n";
    if (curl_easy_perform(curl_) != CURLE_OK || !send_all(request)) {
        close();
        return false;
    }
    const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(kHandshakeMs);
    size_t length;
    while ((length = input_.find("\r\n\r\n")) == std::string::npos) {
        const int state = read();
        if (state == 0) wait(false, 200);
        if (state < 0 || input_.size() > kMaxHeaders || std::chrono::steady_clock::now() > end) {
            close();
            return false;
        }
    }
    const bool accepted = input_.rfind("HTTP/1.1 101", 0) == 0;
    input_.erase(0, length + 4);
    if (!accepted) close();
    return accepted;
}

void Socket::close() {
    if (curl_) curl_easy_cleanup(curl_);
    curl_ = nullptr;
    input_.clear();
    message_.clear();
    in_message_ = false;
}

int Socket::read() {
    char buffer[16384];
    size_t count = 0;
    const CURLcode code = curl_easy_recv(curl_, buffer, sizeof(buffer), &count);
    if (code == CURLE_AGAIN) return 0;
    if (code != CURLE_OK || count == 0) return -1;
    input_.append(buffer, count);
    return 1;
}

bool Socket::send_all(const std::string& data) {
    size_t sent = 0;
    while (sent < data.size()) {
        size_t count = 0;
        const CURLcode code = curl_easy_send(curl_, data.data() + sent, data.size() - sent, &count);
        if (code == CURLE_AGAIN) {
            if (!wait(true, kWriteMs)) return false;
        } else if (code != CURLE_OK) {
            return false;
        }
        sent += count;
    }
    return true;
}

// What a client sends is always masked.
bool Socket::send_frame(int kind, const std::string& content) {
    if (!curl_ || content.size() > 0xFFFF) return false;
    std::string frame(1, static_cast<char>(0x80 | kind));
    if (content.size() < 126) {
        frame += static_cast<char>(0x80 | content.size());
    } else {
        frame += static_cast<char>(0x80 | 126);
        frame += static_cast<char>(content.size() >> 8);
        frame += static_cast<char>(content.size() & 0xFF);
    }
    const std::string mask = random_bytes(4);
    frame += mask;
    for (size_t i = 0; i < content.size(); ++i) frame += static_cast<char>(content[i] ^ mask[i % 4]);
    return send_all(frame);
}

Socket::Event Socket::receive(std::string& text, int timeout_ms) {
    if (!curl_) return Event::Closed;
    bool waited = false;
    for (;;) {
        auto byte = [this](size_t i) { return static_cast<uint64_t>(static_cast<uint8_t>(input_[i])); };
        size_t header = 2;
        uint64_t length = 0;
        bool complete = input_.size() >= header;
        if (complete) {
            length = byte(1) & 0x7F;
            const size_t extra = length == 126 ? 2 : length == 127 ? 8 : 0;
            header += extra;
            complete = input_.size() >= header;
            if (complete && extra) {
                length = 0;
                for (size_t i = 0; i < extra; ++i) length = length << 8 | byte(2 + i);
            }
            // A server never masks.
            if (byte(1) & 0x80 || length > kMaxMessage || message_.size() + length > kMaxMessage) {
                close();
                return Event::Closed;
            }
            complete = complete && input_.size() - header >= length;
        }
        if (complete) {
            const bool last = byte(0) & 0x80;
            const int kind = static_cast<int>(byte(0) & 0x0F);
            const std::string content = input_.substr(header, static_cast<size_t>(length));
            input_.erase(0, header + static_cast<size_t>(length));
            if (kind == kPing) {
                if (!send_frame(kPong, content)) break;
            } else if (kind == kClose) {
                send_frame(kClose, content.substr(0, 2));
                break;
            } else if (kind == kText || kind == kBinary || (kind == kContinue && in_message_)) {
                message_ += content;
                in_message_ = !last;
                if (last) {
                    text = std::move(message_);
                    message_.clear();
                    return Event::Text;
                }
            }
            continue;
        }
        const int state = read();
        if (state < 0) break;
        if (state > 0) continue;
        if (waited) return Event::Nothing;
        wait(false, timeout_ms);
        waited = true;
    }
    close();
    return Event::Closed;
}

} // namespace net
