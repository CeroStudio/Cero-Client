// Shows a 3D scene, and measures the processor that it uses. Started by scene.py.
#include "../../husk/include/husk.hpp"

#include <sys/resource.h>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iterator>
#include <thread>

namespace {

// Seconds of processor used by the whole program.
double used() {
    rusage usage{};
    getrusage(RUSAGE_SELF, &usage);
    auto seconds = [](const timeval& time) { return time.tv_sec + time.tv_usec / 1e6; };
    return seconds(usage.ru_utime) + seconds(usage.ru_stime);
}

bool read_file(const std::string& path, std::string& content) {
    std::ifstream file(path, std::ios::binary);
    content.assign(std::istreambuf_iterator<char>(file), {});
    return !!file;
}

} // namespace

// scene <libhusk.so> <folder> <pictures...>
int main(int argc, char** argv) {
    const std::string folder = argv[2];
    husk::Window ui;
    ui.read = [&](const char* path, std::string& content) { return read_file(folder + "/" + path, content); };
    ui.log = [](const char* message) { printf("log: %s\n", message); };
    std::string error;
    if (!ui.open(argv[1], "Scene", 1100, 600, error)) {
        printf("%s\n", error.c_str());
        return 2;
    }
    int failures = 0;
    auto check = [&](bool ok, const char* what) {
        printf("%s %s\n", ok ? "ok    " : "FAILED", what);
        if (!ok) ++failures;
    };
    for (int i = 3; i < argc; ++i) {
        std::string png;
        const std::string name = argv[i];
        check(read_file(folder + "/" + name + ".png", png) && ui.set_picture(name, png), name.c_str());
    }
    std::string blocks;
    check(read_file(folder + "/blocks.json", blocks) && ui.set_model("world", blocks), "blocks");
    check(!ui.set_model("broken", "{}"), "a broken model is refused");
    check(ui.load("scene.xml"), "scene");

    std::thread([&] {
        using namespace std::chrono;
        std::this_thread::sleep_for(seconds(2));
        const double cores = std::thread::hardware_concurrency();
        auto measure = [&](const char* what, double limit) {
            const auto start = steady_clock::now();
            const double before = used();
            std::this_thread::sleep_for(seconds(8));
            const double share = (used() - before) / duration<double>(steady_clock::now() - start).count();
            printf("%s: %.2f %% of the processor (%.1f %% of a core)\n", what, share * 100 / cores, share * 100);
            check(share / cores < limit, what);
        };
        measure("animated scene", 0.02);
        ui.set("player", "walk", "false");
        std::this_thread::sleep_for(milliseconds(500)); // the last picture
        measure("still scene", 0.001);
        check(ui.snapshot((folder + "/scene.png").c_str(), 1100, 600, 1), "picture");
        printf("%d failure(s)\n", failures);
        fflush(stdout);
        ui.quit();
    }).detach();
    ui.run();
    return failures ? 1 : 0;
}
