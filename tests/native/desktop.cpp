// The icon near the clock and the file picker, driven by desktop.py with lines on the standard input.
#include "../../src/ui/native/desktop.hpp"

#include <cstdio>
#include <iostream>

extern "C" {
#include "../../include/ui/tray.h"
}

int main() {
    setvbuf(stdout, nullptr, _IOLBF, 0);
    desktop::start_tray([] { puts("show"); }, [](const char* id) { printf("action %s\n", id); });
    std::string line;
    while (std::getline(std::cin, line)) {
        if (line == "menu") {
            desktop::set_tray({{"play", "Play"}, {"", ""}, {"", "Folders"}, {"folder:a_b", "My_game é", 1}, {"", "More", 1}, {"deep", "Deep", 2}, {"quit", "Quit"}});
        } else if (line == "menu2") {
            desktop::set_tray({{"new", "New"}, {"play", "Play"}, {"quit", "Quit"}});
        } else if (line == "shown") {
            printf("shown %d\n", desktop::tray_shown());
        } else if (line == "error") {
            desktop::show_error("It <failed>");
            puts("error done");
        } else if (line == "pick") {
            desktop::pick_file("Choose", {{"png", "mp3"}, ""}, 10, [](desktop::PickedFile file) {
                printf("picked name=%s content=%s big=%d none=%d\n", file.name.c_str(), file.content.c_str(), file.too_big, file.no_picker);
            });
        } else if (line == "stop") {
            tray_shutdown();
            tray_shutdown();
            puts("stopped");
        }
    }
    tray_shutdown();
}
