#ifdef _WIN32
#include <winsock2.h> // before windows.h, for curl
#include <ws2tcpip.h>
#else
#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#endif

#include "socket.hpp"
#include "tunnel.hpp"

#include <thread>
#include <vector>

namespace net {
namespace {

#ifdef _WIN32
using Handle = SOCKET;
using Length = int;
constexpr int kFlags = 0;
void close_handle(Handle handle) { closesocket(handle); }
#else
using Handle = int;
using Length = socklen_t;
#ifdef MSG_NOSIGNAL
constexpr int kFlags = MSG_NOSIGNAL;
#else
constexpr int kFlags = 0;
#endif
void close_handle(Handle handle) { ::close(handle); }
#endif

constexpr int kTick = 500;
constexpr size_t kPart = 16 * 1024;
constexpr int kMessagesInARow = 64;

bool valid(Handle handle) { return static_cast<Local>(handle) >= 0; }

sockaddr_in here(int port) {
    sockaddr_in address = {};
    address.sin_family = AF_INET;
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    address.sin_port = htons(static_cast<uint16_t>(port));
    return address;
}

void prepare(Handle handle) {
    const int on = 1;
    setsockopt(handle, IPPROTO_TCP, TCP_NODELAY, reinterpret_cast<const char*>(&on), sizeof(on));
#ifdef SO_NOSIGPIPE
    setsockopt(handle, SOL_SOCKET, SO_NOSIGPIPE, &on, sizeof(on));
#endif
    // A game that hangs.
#ifdef _WIN32
    const DWORD timeout = 30000;
#else
    const timeval timeout = {30, 0};
#endif
    setsockopt(handle, SOL_SOCKET, SO_SNDTIMEO, reinterpret_cast<const char*>(&timeout), sizeof(timeout));
}

bool send_all(Handle handle, const std::string& data) {
    for (size_t sent = 0; sent < data.size();) {
        const auto count = ::send(handle, data.data() + sent, static_cast<Length>(data.size() - sent), kFlags);
        if (count <= 0) return false;
        sent += static_cast<size_t>(count);
    }
    return true;
}

// Waits until one of them can be read. Tells if it is the first one.
bool wait_for(Handle first, Handle second, int timeout_ms) {
#ifdef _WIN32
    fd_set set;
    FD_ZERO(&set);
    FD_SET(first, &set);
    if (second != INVALID_SOCKET) FD_SET(second, &set);
    timeval time = {timeout_ms / 1000, timeout_ms % 1000 * 1000};
    return select(0, &set, nullptr, nullptr, &time) > 0 && FD_ISSET(first, &set);
#else
    pollfd waited[] = {{first, POLLIN, 0}, {second, POLLIN, 0}}; // a negative one is ignored
    return poll(waited, 2, timeout_ms) > 0 && waited[0].revents;
#endif
}

} // namespace

Local connect_here(int port) {
    const Handle handle = socket(AF_INET, SOCK_STREAM, 0);
    if (!valid(handle)) return -1;
    const sockaddr_in address = here(port);
    if (connect(handle, reinterpret_cast<const sockaddr*>(&address), sizeof(address)) == 0) return static_cast<Local>(handle);
    close_handle(handle);
    return -1;
}

void carry(Local local, const std::string& path, const std::string& token, const Wanted& wanted) {
    if (local < 0) return;
    const Handle game = static_cast<Handle>(local);
    prepare(game);
    Socket server;
    std::string text;
    std::vector<char> buffer(kPart);
    bool open = !token.empty() && server.open(path, token);
    while (open && *wanted) {
        int count = 0;
        Socket::Event event = Socket::Event::Nothing;
        while (open && count++ < kMessagesInARow && (event = server.receive(text, 0)) == Socket::Event::Text) open = send_all(game, text);
        if (!open || event == Socket::Event::Closed) break;
        // More can already be read when the last answer was a message.
        if (!wait_for(game, static_cast<Handle>(server.handle()), event == Socket::Event::Text ? 0 : kTick)) continue;
        const auto size = recv(game, buffer.data(), static_cast<Length>(buffer.size()), 0);
        open = size > 0 && server.send_data(std::string(buffer.data(), static_cast<size_t>(size)));
    }
    close_handle(game);
}

int listen_here(const std::string& path, std::function<std::string()> token, const Wanted& wanted) {
    const Handle listener = socket(AF_INET, SOCK_STREAM, 0);
    if (!valid(listener)) return 0;
    sockaddr_in address = here(0);
    Length length = sizeof(address);
    if (bind(listener, reinterpret_cast<const sockaddr*>(&address), sizeof(address)) != 0 || listen(listener, 4) != 0 ||
        getsockname(listener, reinterpret_cast<sockaddr*>(&address), &length) != 0) {
        close_handle(listener);
        return 0;
    }
    std::thread([listener, path, token = std::move(token), wanted] {
        while (*wanted) {
            if (!wait_for(listener, static_cast<Handle>(-1), kTick)) continue;
            const Handle game = accept(listener, nullptr, nullptr);
            if (!valid(game)) continue;
            std::thread([game, path, token, wanted] { carry(static_cast<Local>(game), path, token(), wanted); }).detach();
        }
        close_handle(listener);
    }).detach();
    return ntohs(address.sin_port);
}

} // namespace net
