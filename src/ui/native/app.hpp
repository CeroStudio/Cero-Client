// The native launcher. The screens are in assets/ui, what they do is here.
//
// Everything that touches the members runs on the main thread. The long work goes to another
// thread with work(), which comes back with ui.post().
#pragma once

#include "../../../husk/include/husk.hpp"
#include "storage.hpp"

#include <functional>
#include <map>
#include <string>
#include <vector>

class App;

// "Play" screen: version, start of the game and its progress.
class Play {
public:
    explicit Play(App& app) : app_(app) {}
    void start();
    void refresh_text();
    // From any thread.
    void progress(const std::string& step, int percent);
    void game(bool running);

private:
    void choose(const std::string& version);
    void list_versions(const std::string& search);
    void show_versions(bool shown);
    void launch();
    void close_progress();

    App& app_;
    std::string version_;
    unsigned launch_ = 0;
};

class Friends {
public:
    explicit Friends(App& app) : app_(app) {}
    void start();
    void refresh_text();
    // Asks the server again.
    void update();

private:
    struct Friend {
        std::string name, uuid, status;
    };
    void show();

    App& app_;
    std::vector<Friend> friends_;
    std::map<std::string, bool> heads_;
    bool reachable_ = true;
    bool loaded_ = false;
};

// Library of skins of the player, kept by the server.
class Skins {
public:
    explicit Skins(App& app) : app_(app) {}
    void start();
    void refresh_text();
    void open();

private:
    struct Skin {
        std::string id, name;
        bool slim = false, favorite = false, worn = false;
    };
    void show();
    void show_selected();
    void select(const std::string& id);
    void receive(std::vector<Skin> skins);
    void wear();
    void toggle_favorite();
    void remove();
    void import();
    void fail(const std::string& error);
    void busy(bool busy);
    Skin* selected();

    App& app_;
    std::vector<Skin> skins_;
    std::map<std::string, std::string> pictures_;
    std::string selected_;
    bool favorites_only_ = false;
    bool loaded_ = false;
};

class App {
public:
    husk::Window ui;

    bool open(std::string& error);
    // Until the player quits.
    void run();

    void show_page(const std::string& page);
    void work(std::function<void()> job);
    void confirm(const std::string& title, const std::string& text, const std::string& action, std::function<void()> then);
    // Skin worn by the player, for the "Play" screen.
    void set_player_skin(const std::string& png);
    void show_window();
    void hide_window();
    const std::string& page() const { return page_; }

private:
    void bind();
    void show_settings();
    void enter();
    void sign_in();
    void sign_out();
    void refresh_text();

    std::string page_;
    storage::Account account_;
    std::function<void()> confirmed_;
    bool tray_ = false;
    Play play_{*this};
    Friends friends_{*this};
    Skins skins_{*this};
};
