// Carries the connection between two games through our server. The games only see this computer.
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>

namespace net {

// Shared with the threads: false stops them.
using Wanted = std::shared_ptr<std::atomic<bool>>;
using Local = intptr_t;

// Connection to a port of this computer, or -1.
Local connect_here(int port);
// Between this connection and this path of our server, until one of them stops. Closes it.
void carry(Local local, const std::string& path, const std::string& token, const Wanted& wanted);
// Opens a port that only this computer can reach: each connection is carried to this path. Returns the port, or 0.
int listen_here(const std::string& path, std::function<std::string()> token, const Wanted& wanted);

} // namespace net
