// How long the games are open.
#pragma once

#include <condition_variable>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

// Counts while a game runs, and gives what is new every minute: a launcher that stops loses very little.
// From any thread.
class Playtime {
public:
    using Save = std::function<void(long seconds)>;

    void begin(const std::string& game, Save save);
    // Saves the rest before it returns.
    void end(const std::string& game);
    void end_all();

private:
    struct Count {
        std::mutex mutex;
        std::condition_variable wake;
        bool over = false;
        std::thread thread;
    };

    std::mutex mutex_;
    std::map<std::string, std::unique_ptr<Count>> counts_;
};
