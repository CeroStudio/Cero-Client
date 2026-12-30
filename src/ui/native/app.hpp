// The native launcher. The screens are in assets/ui, what they do is here.
//
// Everything that touches the members runs on the main thread. The long work goes to another
// thread with work(), which comes back with ui.post().
#pragma once

#include "../../../husk/include/husk.hpp"
#include "content.hpp"
#include "desktop.hpp"
#include "modpack.hpp"
#include "notifications.hpp"
#include "playtime.hpp"
#include "storage.hpp"
#include "tunnel.hpp"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <vector>

class App;

// Versions of the game, from Mojang.
struct Game {
    std::string id;
    bool release = false;
};
struct Games {
    std::vector<Game> all; // the newest first
    std::string latest;
};
// Asks the site, and without connection takes the list of the last time. Never on the main thread.
Games find_all_games();

// "Play" screen: version, start of the game and its progress.
class Play {
public:
    explicit Play(App& app) : app_(app) {}
    void start();
    void refresh_text();
    // From any thread.
    void progress(const std::string& step, int percent);
    void game(bool running);
    // False if this version is not in the list, or if a game already runs.
    bool launch(const std::string& version);
    void show_versions(bool shown);
    void launch();
    void stop();
    bool running() const { return running_; }
    // "Play 1.21.4".
    std::string label() const;

private:
    void choose(const std::string& version);
    void choose_loader(bool vanilla);
    std::vector<std::string> versions() const;
    void find_pictures();
    void find_versions();
    void list_versions();
    void list_releases();
    void save() const;
    void close_progress();
    void show_time();

    App& app_;
    std::string version_;
    std::string started_; // version of the game that runs
    bool vanilla_ = false, choosing_ = false, pictures_ = false, running_ = false;
    std::vector<std::string> released_; // by Mojang, when it is known
    unsigned launch_ = 0;
};

// Separate installs of the game, each with its version, its loader and its files.
class Instances {
public:
    explicit Instances(App& app) : app_(app) {}
    struct Instance {
        std::string id, name, game, loader, build; // no build: the latest
        long ram = 0, created = 0, played = 0;     // no ram: the one of the settings
        long time = 0;                             // in the game, in seconds
    };
    void start();
    void open();
    void refresh_text();
    // The last played first.
    const std::vector<Instance>& list() const { return instances_; }
    void launch(const std::string& id);
    const Instance* find(const std::string& id) const;
    static std::string loader_name(const std::string& id);

private:
    enum class State { idle, preparing, running, closing };
    struct Launch {
        State state = State::idle;
        std::string step, error;
        int percent = 0;
        unsigned game = 0; // number of the registry
    };

    void load();
    void show();
    void show_state(const std::string& id);

    void progress(const std::string& id, const std::string& step, int percent);
    void game(const std::string& id, bool running);
    void stop(const std::string& id);

    void open_new();
    void fail_new(const std::string& text);
    void find_games();
    void list_games();
    void find_loaders();
    void list_loaders(const std::string& answer);
    void create();

    void open_edit(const std::string& id);
    void show_ram();
    void save();
    void ask_remove(const std::string& id);

    App& app_;
    std::vector<Instance> instances_;
    std::map<std::string, Launch> launches_;

    // Window "new instance".
    std::vector<Game> games_;
    std::string latest_, game_, loader_ = "vanilla", build_;
    std::string marked_; // the row of the chosen game, if the search shows it
    std::map<std::string, std::string> answers_; // of the sites of the loaders
    unsigned question_ = 0;
    bool snapshots_ = false, ready_ = false;

    // Window "edit".
    std::string edited_;
    long ram_ = 0;
    bool own_ram_ = false;
};

// Mods, resource packs and shaders of an instance.
class Catalog {
public:
    explicit Catalog(App& app) : app_(app) {}
    void start();
    void open(const Instances::Instance& instance);
    void open_modpacks();
    // A file of the player.
    void import(std::string content);
    // Not while it is being installed.
    void close_pack();
    void close_share();
    void close_key();
    void close_details();
    void refresh_text();

private:
    void choose(content::Kind kind);
    void browse(bool browsing);
    void say(const std::string& text, bool error);
    bool changing_allowed();
    void load(bool identify);
    void show_files();
    void show_file(size_t index);
    void find_updates();
    void find_sites();
    void search(bool more);
    void show_found();
    void show_project(size_t index);
    void show_state();
    void install(content::Site site, const std::vector<std::string>& projects);
    void ask_remove(size_t index);
    void open_pack(size_t index);
    void choose_release(size_t index);
    void install_pack();
    void work_on_pack(const std::string& title, std::function<modpack::Result(const modpack::Progress&)> job);
    void open_details(content::Project project, bool installed);
    void show_details();
    void show_details_state();
    void show_pack_error(const std::string& key);
    void pick_pack();
    void open_share();
    void show_share(const char* part, const std::string& error);
    modpack::Progress share_progress();
    void share_file();
    void share_key();
    void open_key();
    void use_key();
    void show_picture(const std::string& key, const std::string& url);
    void next_picture();
    void forget_pictures();

    App& app_;
    std::string id_;
    content::Target target_;
    std::string name_, build_; // of the instance
    content::Kind kind_ = content::Kind::mod;
    content::Site site_ = content::Site::modrinth;
    bool browsing_ = false, loaded_ = false, searching_ = false, failed_ = false, more_ = false;
    std::vector<content::Item> files_;
    std::vector<content::Project> found_;
    std::set<std::string> outdated_, busy_; // files, projects
    std::set<std::string> pictures_; // by address
    std::vector<std::string> wanted_pictures_;
    int loading_pictures_ = 0;
    bool curseforge_ = false;
    unsigned view_ = 0; // changes with the instance or the kind

    // Window about a project.
    content::Details details_;
    bool details_open_ = false, details_installed_ = false;
    size_t details_index_ = 0; // of found_
    unsigned details_question_ = 0;

    // Window of a modpack.
    std::vector<content::PackRelease> releases_;
    std::string pack_;
    size_t release_ = 0;
    unsigned pack_question_ = 0;
    std::shared_ptr<std::atomic<bool>> pack_stop_; // while one is installed
    std::shared_ptr<std::atomic<bool>> share_stop_; // while one is prepared for a friend
    std::string shared_key_;

    std::shared_ptr<std::atomic<unsigned>> question_ = std::make_shared<std::atomic<unsigned>>(0);
};

namespace net {
class Socket;
struct Reply;
}

// Friends, requests and who is online.
class Friends {
public:
    explicit Friends(App& app) : app_(app) {}
    void bind();
    void sign_in();
    void sign_out();
    void refresh_text();
    // The invitations changed.
    void refresh() { show(); }
    // What the friends see: "online" or "ingame". From any thread.
    void set_status(const std::string& status);
    // A game with CeroClient runs: its other players may show the logo next to the name.
    void set_client(bool running);

    struct Friend {
        std::string name, uuid, status;
    };
    // Those in game first, then online.
    const std::vector<Friend>& list() const { return friends_; }
    bool reachable() const { return reachable_; }
    size_t requests() const { return incoming_.size(); }
    void open_add();
    void open_requests();
    bool loaded() const { return loaded_; }
    // Picture of a player in the element "key/head".
    void show_head(const std::string& key, const std::string& uuid);
    // The same picture, or nothing yet.
    std::string head(const std::string& uuid) const;

private:
    void live();
    void listen(net::Socket& socket, unsigned session);
    void receive(const std::string& text, unsigned session);
    bool update();
    unsigned session();
    void add();
    void ask_remove(const std::string& uuid);
    void change(const char* method, const std::string& path, const std::string& body, const std::string& uuid);
    void show();
    void show_requests();

    App& app_;
    std::vector<Friend> friends_, incoming_, outgoing_;
    std::map<std::string, std::string> heads_; // empty until it arrives
    bool reachable_ = true;
    bool loaded_ = false;
    bool adding_ = false;
    bool started_ = false;
    // Numbers of the last question to the server and of the answer that is shown.
    std::atomic<unsigned> asked_{0};
    unsigned shown_ = 0;

    // Shared with the thread of live().
    std::mutex mutex_;
    std::condition_variable wake_;
    unsigned session_ = 0; // changes with the account
    bool signed_in_ = false;
    std::string status_ = "online";
    bool client_ = false;
};

// Messages between friends, with files. The events of the server come from Friends.
class Chat {
public:
    explicit Chat(App& app) : app_(app) {}
    void bind();
    void sign_out();
    // The connection to the server is new: something may have been missed.
    void refresh();
    // "message", "message_edited" or "message_deleted".
    void receive(const std::string& event);
    // The friends changed.
    void show_people();
    int unread() const;
    void open(const std::string& uuid);
    // The player comes to the page.
    void look();
    // Adds a file to the message that is being written.
    void attach(const std::string& name, const std::string& content);
    void cancel();
    void refresh_text();
    // Request of the menu in the game. Empty when the game stops.
    void from_game(const std::string& request);
    // Each head is given once to a game.
    void tell_game_head(const std::string& uuid);

private:
    struct File {
        std::string id, name, mime, kind;
        double size = 0;
    };
    struct Message {
        double id = 0, sent = 0;
        bool mine = false, edited = false;
        std::string text;
        std::vector<File> files;
    };
    struct Upload {
        int number = 0;
        double id = 0; // given by the server at the end
        std::string name, kind;
        double progress = 0;
        std::shared_ptr<std::atomic<bool>> wanted;
    };
    struct Conversation {
        std::vector<Message> messages; // the oldest first
        std::vector<Upload> uploads;
        std::string draft;
        int unread = 0;
        bool loaded = false, loading = false, complete = false, sending = false;
    };
    using Answer = std::function<void(const net::Reply&)>;

    // Asks the server, then comes back to the main thread if the player is still the same.
    void ask(std::function<net::Reply(const std::string& token)> question, Answer then);
    void ask(const char* method, const std::string& path, const std::string& body, Answer then);
    Conversation* opened();
    bool looking() const;
    static Message read(const cJSON* json, const std::string& other);
    // Returns true if it is the last one of the conversation.
    static bool put(Conversation& conversation, Message message);

    void load(const std::string& uuid, bool older);
    void send();
    void edit(const std::string& id);
    void save(const std::string& text);
    void stop_editing();
    void remove(double id);
    void forget(double id);

    void pick();
    void upload(const std::string& uuid, const std::string& name, const std::string& content);
    void next_picture();
    void view(const File& file);
    void open_file(const File& file);
    void show_quota(const cJSON* quota);

    void show_header();
    void show_messages();
    void show_message(const Message& message);
    void show_uploads();
    void show_state();
    void show_unread();
    // Nothing happens without a game.
    void tell_game_people();
    void tell_game_messages(const std::string& uuid);
    void notify(const std::string& uuid, const Message& message);
    void tell_game_new(const std::string& uuid, const Message& message);
    void tell_game_failure(const std::string& uuid, const std::string& text, const std::string& error);
    void tell_game_picture(const std::string& id, int size);
    void ask_players(const cJSON* ids);
    void send_from_game(const std::string& uuid, const std::string& text);
    void fail(const std::string& error);

    App& app_;
    unsigned session_ = 0; // changes with the account
    std::map<std::string, Conversation> conversations_;
    std::string open_, editing_, viewing_, last_day_;
    bool game_ = false;
    std::string game_open_; // conversation shown in the game
    std::set<std::string> game_heads_;
    std::map<std::string, bool> pictures_; // false: cannot be shown
    bool loading_picture_ = false;
    int uploads_ = 0;
};

// A player opens the world of the game to a friend. The events of the server come from Friends.
class Worlds {
public:
    explicit Worlds(App& app) : app_(app) {}
    void bind();
    void sign_out();
    // "world_invite", "world_closed" or "world_join".
    void receive(const std::string& event);
    // Request of the menu in the game. Empty when the game stops.
    void from_game(const std::string& request);
    bool invited_by(const std::string& uuid) const { return invitations_.count(uuid) > 0; }
    // Also when it could not start: the next one does not join.
    void game_ended() { joining_.clear(); }
    // Shows the invitation of this friend.
    void open(const std::string& uuid);
    // Starts the game to join this friend.
    void accept(const std::string& uuid);

private:
    struct Invitation {
        std::string name, version;
    };
    static void stop(net::Wanted& wanted);
    void launch();
    void invite(const std::string& uuid, const std::string& version, int port);
    void join(const std::string& uuid);
    void close();

    App& app_;
    std::map<std::string, Invitation> invitations_;
    std::string shown_;
    std::string joining_; // when its game is started
    std::string visited_;
    bool game_ = false;
    int port_ = 0; // of the world in the game
    net::Wanted hosting_, visiting_;
};

// Library of skins of the player, kept by the server.
class Skins {
public:
    explicit Skins(App& app) : app_(app) {}
    void start();
    void refresh_text();
    // From the game, through the bridge. Empty when it stops.
    void from_game(const std::string& request);
    void open();
    // The account changed: finds the cape it wears.
    void follow_account();

private:
    struct Skin {
        std::string id, name;
        bool slim = false, favorite = false, worn = false;
    };
    // One that the player had, for laby.net.
    struct Old {
        std::string hash, day;
        bool slim = false, worn = false;
    };
    struct Cape {
        std::string id, name;
    };
    enum class Tab { all, favorites, history, capes };
    // Those of CeroClient are only seen by its players, and go before the one of Mojang.
    struct Worn {
        std::string cero, mojang;
        const std::string& shown() const { return cero.empty() ? mojang : cero; }
    };

    void open_tab(Tab tab);
    void show();
    void show_selected();
    void select(const std::string& id);
    void receive(std::vector<Skin> skins);
    void wear(const std::string& id);
    void wear_old(const Old& old);
    void worn(const std::string& id, const std::string& old, const std::string& png);
    void toggle_favorite();
    void remove();
    void import();
    void open_history();
    void show_history();
    std::string date_of(const Old& old) const;
    void load_capes();
    void show_capes();
    void show_worn_cape();
    void wear_cape(const std::string& cape);
    void fail(const std::string& error);
    void busy(bool busy);
    void wearing(bool wearing);
    void tell_game();
    void tell_game_picture(const std::string& name, const std::string& png);
    void tell_game_cape();
    Skin* selected();
    const Old* selected_old() const;

    App& app_;
    std::vector<Skin> skins_;
    std::map<std::string, std::string> pictures_;
    std::string selected_;
    std::vector<Old> history_;
    std::string selected_old_;
    std::vector<Cape> capes_, mojang_capes_;
    Worn worn_;
    Tab tab_ = Tab::all;
    std::string owner_; // the account of all this
    std::chrono::steady_clock::time_point mojang_asked_;
    bool loaded_ = false;
    bool history_loaded_ = false, history_asked_ = false;
    bool cape_busy_ = false;
    bool wearing_ = false;
    std::string error_;
    // The game, and its page of the skins.
    bool game_ = false, game_page_ = false, game_history_ = false;
    std::map<std::string, std::string> told_; // pictures
};

// One of the files that come with the launcher.
bool read_asset(const char* path, std::string& content);

// Color of the interface, chosen by the player.
std::string accent_color();

// Every change is saved at once.
class Settings {
public:
    explicit Settings(App& app) : app_(app) {}
    void start();
    void show();
    void open(const std::string& section);
    void show_accounts();

private:
    void show_ram();
    void show_network();
    void show_disk();
    void ask_clear(const std::string& part);
    void clear(const std::string& part);
    // The rich presence of Discord follows the settings.
    void refresh_discord();
    void save_number(const char* key, const std::string& value);
    void reset();

    App& app_;
    unsigned measure_ = 0; // of the disk, the last one asked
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
    // Empty without a cape.
    void set_player_cape(const std::string& png);
    // The menu of the game shows the player too.
    void from_game(const std::string& request);
    // A game started or stopped. From any thread.
    void game_changed(bool running);
    void set_playing(bool playing) { friends_.set_status(playing ? "ingame" : "online"); }
    void show_window();
    void hide_window();
    // What the player chose for the button that closes the window.
    void close_window();
    // The player can see this page.
    bool sees(const std::string& page) const { return page_ == page && !hidden_; }
    // The launcher is the window that the player uses.
    bool focused() const { return focused_ && !hidden_; }
    const storage::Account& account() const { return account_; }
    // Several accounts can be kept, one is in use.
    void sign_in();
    void ask_sign_out() { ask_remove_account(account_); }
    void ask_remove_account(const storage::Account& account);
    void use_account(const std::string& uuid);
    void open_offline();
    bool changing_account() const { return changing_account_; }
    // The menu of the icon near the clock, when something it shows changes.
    void refresh_tray();
    const std::vector<desktop::Line>& tray() const { return tray_lines_; }
    void tray_action(const std::string& id);
    // After a change of language.
    void refresh_text();
    Friends& friends() { return friends_; }
    Chat& chat() { return chat_; }
    Worlds& worlds() { return worlds_; }
    Skins& skins() { return skins_; }
    Play& play() { return play_; }
    Catalog& catalog() { return catalog_; }
    Playtime& playtime() { return playtime_; }
    Notifications& notifications() { return notifications_; }

private:
    void bind();
    void enter(const std::string& page);
    void leave();
    bool draw_cape(const std::string& png);
    void tell_game_player();
    // "job" changes the file of the accounts.
    void change_account(std::function<bool()> job, std::function<void()> failed = nullptr);
    void show_login();
    void add_offline();

    std::string page_;
    storage::Account account_;
    std::string player_skin_, player_cape_;
    std::string game_player_; // the game keeps its account when another one is used here
    std::function<void()> confirmed_;
    bool changing_account_ = false, signing_in_ = false;
    bool tray_ = false, hidden_ = false, focused_ = true;
    std::vector<desktop::Line> tray_lines_;
    Playtime playtime_;
    Notifications notifications_{*this};
    Settings settings_{*this};
    Play play_{*this};
    Instances instances_{*this};
    Catalog catalog_{*this};
    Friends friends_{*this};
    Chat chat_{*this};
    Worlds worlds_{*this};
    Skins skins_{*this};
};
