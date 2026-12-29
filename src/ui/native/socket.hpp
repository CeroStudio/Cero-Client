// WebSocket to our server, over a connection of curl: its own WebSockets are missing from many systems.
// A socket belongs to the thread that opened it.
#pragma once

#include <cstdint>
#include <string>

typedef void CURL;

namespace net {

std::string base64(const std::string& bytes);

class Socket {
public:
    enum class Event { Text, Nothing, Closed };

    Socket() = default;
    ~Socket() { close(); }
    Socket(const Socket&) = delete;
    Socket& operator=(const Socket&) = delete;

    // The path is on our server.
    bool open(const std::string& path, const std::string& token = "");
    bool send(const std::string& text) { return send_frame(kText, text); }
    bool send_data(const std::string& data) { return send_frame(kBinary, data); }
    // Waits for a message, up to this time.
    Event receive(std::string& text, int timeout_ms);
    void close();
    // Of the system, or -1.
    intptr_t handle() const;

private:
    enum Kind { kContinue = 0, kText = 1, kBinary = 2, kClose = 8, kPing = 9, kPong = 10 };

    bool send_all(const std::string& data);
    bool send_frame(int kind, const std::string& content);
    // 1: something was read, 0: nothing yet, -1: closed.
    int read();
    bool wait(bool to_write, int timeout_ms);

    CURL* curl_ = nullptr;
    std::string input_, message_;
    bool in_message_ = false;
};

} // namespace net
