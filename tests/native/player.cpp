// The native launcher of one player, driven by friends.py, chat.py, game.py, instances.py and settings.py through a socket: one command per line, one answer per line.
#include "../../src/ui/native/app.hpp"

#include <curl/curl.h>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <sys/socket.h>
#include <sys/un.h>
#include <thread>
#include <unistd.h>

extern "C" {
#include "../../include/app/app.h"
#include "../../include/app/app_state.h"
#include "../../include/app/assets_loader.h"
#include "../../include/config/config.h"
#include "../../include/launch/launch_minecraft.h"
#include "../../include/ipc/bridge.h"
#include "../../include/net/download.h"
}

namespace {

std::string answer(App& app, const std::string& command, const std::string& id, const std::string& value) {
    husk::Window& ui = app.ui;
    if (command == "click") {
        const bool ok = ui.click(id);
        std::this_thread::sleep_for(std::chrono::milliseconds(60)); // the main thread answers
        return ok ? "ok" : "no";
    }
    if (command == "value") return ui.value(id);
    if (command == "type") ui.set(id, "value", value);
    if (command == "shot") return ui.snapshot(id.c_str(), 1100, 600, 1) ? "ok" : "no";
    if (command == "hover") {
        ui.set(id, "hover", "true");
        std::this_thread::sleep_for(std::chrono::milliseconds(700));
    }
    if (command == "submit") {
        ui.set(id, "submit", "true");
        std::this_thread::sleep_for(std::chrono::milliseconds(60));
    }
    if (command == "top") ui.set(id, "scroll", "start");
    if (command == "scroll") ui.set(id, "scroll", "end");
    if (command == "attach") {
        std::string content;
        if (!storage::read(id, content, 64 * 1024 * 1024)) return "no";
        ui.post([&app, name = id.substr(id.rfind('/') + 1), content] { app.chat().attach(name, content); });
    }
    if (command == "import") {
        std::string content;
        if (!storage::read(id, content, 64 * 1024 * 1024)) return "no";
        ui.post([&app, content] { app.catalog().import(content); });
    }
    if (command == "bridge") return std::to_string(local_bridge_port) + " " + std::getenv("CEROCLIENT_KEY");
    if (command == "fetch") { // seconds to download a file four times at once
        std::vector<std::string> paths;
        std::vector<download_job_t> jobs;
        for (int i = 0; i < 4; ++i) paths.push_back(value + std::to_string(i));
        for (const std::string& path : paths) jobs.push_back({id.c_str(), path.c_str()});
        const auto start = std::chrono::steady_clock::now();
        const int done = download_files_parallel(jobs.data(), 4, 4);
        return done == 4 ? std::to_string(std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count()) : "no";
    }
    if (command == "hide") {
        ui.post([&app] { app.hide_window(); });
        std::this_thread::sleep_for(std::chrono::milliseconds(300));
    }
    if (command == "run") return std::system(id.c_str()) == 0 ? "ok" : "no"; // in the session of the test
    if (command == "notice-value") return app.notifications().window().is_open() ? app.notifications().window().value(id) : "";
    if (command == "notice-click") return app.notifications().window().click(id) ? "ok" : "no";
    if (command == "focused") return app.focused() ? "yes" : "no";
    if (command == "sees") return app.sees(id) ? "yes" : "no";
    if (command == "playing") app.set_playing(id == "yes");
    if (command == "quit") ui.quit();
    return "ok";
}

void listen_to(App& app, const char* path) {
    const int server = socket(AF_UNIX, SOCK_STREAM, 0);
    sockaddr_un address = {};
    address.sun_family = AF_UNIX;
    std::string(path).copy(address.sun_path, sizeof(address.sun_path) - 1);
    if (bind(server, reinterpret_cast<sockaddr*>(&address), sizeof(address)) != 0 || listen(server, 1) != 0) _Exit(3);
    const int client = accept(server, nullptr, nullptr);
    std::string input;
    char buffer[1024];
    for (ssize_t count; (count = read(client, buffer, sizeof(buffer))) > 0;) {
        input.append(buffer, static_cast<size_t>(count));
        for (size_t end; (end = input.find('\n')) != std::string::npos; input.erase(0, end + 1)) {
            std::string parts[3];
            size_t part = 0;
            for (const char c : input.substr(0, end)) {
                if (c == '\t' && part < 2) ++part;
                else parts[part] += c;
            }
            const std::string line = answer(app, parts[0], parts[1], parts[2]) + "\n";
            if (write(client, line.data(), line.size()) < 0) return;
        }
    }
    app.ui.quit(); // the test stopped
}

} // namespace

int main(int, char** argv) {
    curl_global_init(CURL_GLOBAL_DEFAULT);
    init_config();
    bridge_start();
    if (!assets_load(argv[1], argv[0])) return 2;
    g_start_timestamp = std::time(nullptr);
    launcher_start_discord();
    auto* app = new App();
    std::string error;
    if (!app->open(error)) return 2;
    std::thread([app, path = argv[2]] { listen_to(*app, path); }).detach();
    app->run();
    _Exit(0);
}
