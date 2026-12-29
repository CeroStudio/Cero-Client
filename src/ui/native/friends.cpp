#include "app.hpp"
#include "net.hpp"
#include "socket.hpp"

#include <algorithm>
#include <chrono>
#include <thread>

using Clock = std::chrono::steady_clock;
using net::escaped;

namespace {

constexpr auto kPeriod = std::chrono::seconds(30);
constexpr auto kFirstRetry = std::chrono::seconds(1);
// The server sends something every 30 seconds.
constexpr int kTick = 500;

int order(const std::string& status) {
    return status == "ingame" ? 0 : status == "online" ? 1 : 2;
}

std::string known_status(const std::string& status) {
    if (status == "away") return "online";
    return status == "ingame" || status == "online" ? status : "offline";
}


std::string object_with(const char* key, const std::string& value) {
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), key, value.c_str());
    return print_json(json);
}

// Text to show for a refusal of the server.
std::string error_of(const net::Reply& reply) {
    if (reply.status == 0) return "skins.error.offline";
    if (reply.status == 401) return "skins.error.session";
    const std::string error = text_of(parse_json(reply.body).get(), "error");
    if (error == "user_not_found") return "friends.error.notFound";
    if (error == "cannot_add_self") return "friends.error.self";
    if (error == "already_friends") return "friends.error.already";
    if (error == "already_requested") return "friends.error.requested";
    if (error == "blocked") return "friends.error.blocked";
    if (error == "invalid_username") return "friends.error.name";
    return "skins.error.generic";
}

} // namespace

void Friends::bind() {
    husk::Window& ui = app_.ui;
    ui.on_click("add-friend", [this] { open_add(); });
    ui.on_click("friend-add-cancel", [this] { app_.ui.set_hidden("friend-add", true); });
    ui.on_click("friend-add-send", [this] { add(); });
    ui.on("submit", "friend-name", [this](const std::string&) { add(); });
    ui.on("change", "friend-name", [this](const std::string&) { app_.ui.set_text("friend-add-message", ""); });
    ui.on_click("requests", [this] { open_requests(); });
    ui.on_click("requests-close", [this] { app_.ui.set_hidden("requests-dialog", true); });
    ui.on_row("click", "friend", [this](const std::string& uuid, const std::string& part) {
        if (part == "remove") ask_remove(uuid);
        if (part == "world") app_.worlds().open(uuid);
    });
    ui.on_row("click", "request", [this](const std::string& uuid, const std::string& part) {
        app_.ui.set_disabled("request:" + uuid, true);
        if (part == "accept") change("POST", "/api/friends/accept", object_with("uuid", uuid), uuid);
        else change("DELETE", "/api/friends/" + escaped(uuid), "", uuid);
    });
    show();
    show_requests();
}

void Friends::sign_in() {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        ++session_;
        signed_in_ = true;
        status_ = "online";
    }
    wake_.notify_all();
    if (started_) return;
    started_ = true;
    std::thread([this] { live(); }).detach();
}

void Friends::sign_out() {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        ++session_;
        signed_in_ = false;
    }
    wake_.notify_all();
    friends_.clear();
    incoming_.clear();
    outgoing_.clear();
    reachable_ = true;
    loaded_ = false;
    for (const char* id : {"friend-add", "requests-dialog"}) app_.ui.set_hidden(id, true);
    show();
    show_requests();
}

void Friends::set_status(const std::string& status) {
    std::lock_guard<std::mutex> lock(mutex_);
    status_ = status;
}

void Friends::set_client(bool running) {
    std::lock_guard<std::mutex> lock(mutex_);
    client_ = running;
}

unsigned Friends::session() {
    std::lock_guard<std::mutex> lock(mutex_);
    return session_;
}

// Keeps a connection to the server: it says at once what changes, and shows the player online.
// Without it, the list is asked again from time to time.
void Friends::live() {
    auto retry = kFirstRetry;
    for (;;) {
        unsigned session;
        {
            std::unique_lock<std::mutex> lock(mutex_);
            wake_.wait(lock, [this] { return signed_in_; });
            session = session_;
        }
        const std::string token = storage::token();
        net::Socket socket;
        if (!token.empty() && socket.open("/ws?token=" + escaped(token))) {
            const auto begin = Clock::now();
            listen(socket, session);
            if (Clock::now() - begin > kPeriod) retry = kFirstRetry;
        } else {
            update();
        }
        std::unique_lock<std::mutex> lock(mutex_);
        wake_.wait_for(lock, retry, [&] { return session_ != session; });
        retry = session_ != session ? kFirstRetry : std::min<std::chrono::seconds>(retry * 2, kPeriod);
    }
}

// Until the connection stops or the player signs out.
void Friends::listen(net::Socket& socket, unsigned session) {
    std::string sent, text;
    bool client_sent = false;
    auto last = Clock::now();
    update();
    app_.ui.post([this, session] {
        if (session == this->session()) app_.chat().refresh();
    });
    for (;;) {
        std::string status;
        bool client;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (session_ != session) return;
            status = status_;
            client = client_;
        }
        if (client != client_sent) {
            if (!socket.send(std::string("{\"type\":\"client\",\"value\":\"") + (client ? "on" : "off") + "\"}")) return;
            client_sent = client;
        }
        if (status != sent) {
            if (!socket.send("{\"type\":\"status\",\"value\":\"" + status + "\"}")) return;
            sent = status;
        }
        switch (socket.receive(text, kTick)) {
        case net::Socket::Event::Closed:
            return;
        case net::Socket::Event::Nothing:
            // Nothing to see on this side of a connection that died: the list tells it.
            if (Clock::now() - last > kPeriod * 4) {
                last = Clock::now();
                if (!update()) return;
            }
            break;
        case net::Socket::Event::Text:
            last = Clock::now();
            receive(text, session);
            break;
        }
    }
}

void Friends::receive(const std::string& text, unsigned session) {
    Json json = parse_json(text);
    const std::string type = text_of(json.get(), "type");
    if (type == "friend_status") {
        app_.ui.post([this, session, uuid = text_of(json.get(), "uuid"), status = known_status(text_of(json.get(), "status"))] {
            if (session != this->session()) return;
            auto found = std::find_if(friends_.begin(), friends_.end(), [&](const Friend& one) { return one.uuid == uuid; });
            if (found == friends_.end()) return app_.work([this] { update(); });
            found->status = status;
            // An answer asked before this message is older than it.
            shown_ = asked_;
            show();
        });
    } else if (type.rfind("friend_", 0) == 0) {
        const bool request = type == "friend_request";
        if (request || type == "friend_accepted") {
            const cJSON* player = cJSON_GetObjectItemCaseSensitive(json.get(), request ? "from" : "by");
            app_.ui.post([this, session, request, uuid = text_of(player, "uuid"), name = text_of(player, "username")] {
                if (session != this->session() || uuid.empty()) return;
                app_.notifications().show(request ? "requests" : "chat:" + uuid, uuid, name, app_.ui.tr(request ? "notifications.request" : "notifications.accepted"));
            });
        }
        update();
    } else if (type.rfind("world_", 0) == 0) {
        app_.ui.post([this, session, text] {
            if (session == this->session()) app_.worlds().receive(text);
        });
    } else if (type.rfind("message", 0) == 0) {
        app_.ui.post([this, session, text] {
            if (session == this->session()) app_.chat().receive(text);
        });
    }
}

// From any thread but the main one: it waits for the server.
bool Friends::update() {
    const unsigned session = this->session();
    const unsigned asked = ++asked_;
    const std::string token = storage::token();
    const net::Reply list = token.empty() ? net::Reply{401, ""} : net::request("GET", net::kApi + "/api/friends", token);
    const net::Reply requests = list.ok() ? net::request("GET", net::kApi + "/api/friends/requests", token) : net::Reply{};
    std::vector<Friend> friends, incoming, outgoing;
    const cJSON* item;
    Json json = parse_json(list.body);
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "friends")) {
        Friend one{text_of(item, "name"), text_of(item, "uuid"), known_status(text_of(item, "status"))};
        if (!one.uuid.empty()) friends.push_back(std::move(one));
    }
    json = parse_json(requests.body);
    auto read = [&](const char* name, std::vector<Friend>& target) {
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), name)) {
            Friend one{text_of(item, "username"), text_of(item, "uuid"), ""};
            if (!one.uuid.empty()) target.push_back(std::move(one));
        }
    };
    read("incoming", incoming);
    read("outgoing", outgoing);
    app_.ui.post([this, session, asked, friends, incoming, outgoing, ok = list.ok(), requests_ok = requests.ok()] {
        if (session != this->session()) return;
        // Something more recent is already shown: this answer may be out of date.
        if (asked < shown_ || (asked == shown_ && loaded_)) {
            if (asked == asked_) app_.work([this] { update(); });
            return;
        }
        shown_ = asked;
        reachable_ = ok;
        loaded_ = true;
        if (ok) friends_ = friends;
        // Nobody knows who is online without the server.
        else for (Friend& one : friends_) one.status = "offline";
        if (requests_ok) {
            incoming_ = incoming;
            outgoing_ = outgoing;
        }
        show();
        show_requests();
    });
    return list.ok();
}

void Friends::open_requests() {
    app_.ui.set_hidden("requests-message", true);
    app_.ui.set_hidden("requests-dialog", false);
    app_.work([this] { update(); });
}

void Friends::open_add() {
    husk::Window& ui = app_.ui;
    ui.set("friend-name", "value", "");
    ui.set_text("friend-add-message", "");
    ui.set_hidden("friend-add", false);
    ui.focus("friend-name");
}

void Friends::add() {
    husk::Window& ui = app_.ui;
    if (adding_) return;
    std::string name = ui.value("friend-name");
    name.erase(std::remove(name.begin(), name.end(), ' '), name.end());
    if (name.empty()) return ui.set_tr("friend-add-message", "friends.error.name");
    adding_ = true;
    ui.set_disabled("friend-add-send", true);
    app_.work([this, name, session = session()] {
        const net::Reply reply = net::request("POST", net::kApi + "/api/friends/add", storage::token(), object_with("username", name));
        app_.ui.post([this, reply, session] {
            adding_ = false;
            app_.ui.set_disabled("friend-add-send", false);
            if (session != this->session()) return;
            if (reply.ok()) app_.ui.set_hidden("friend-add", true);
            else app_.ui.set_tr("friend-add-message", error_of(reply));
        });
        if (reply.ok()) update();
    });
}

void Friends::ask_remove(const std::string& uuid) {
    auto found = std::find_if(friends_.begin(), friends_.end(), [&](const Friend& one) { return one.uuid == uuid; });
    if (found == friends_.end()) return;
    app_.confirm("friends.removeTitle", "friends.removeHint", "friends.remove", [this, uuid] {
        change("DELETE", "/api/friends/" + escaped(uuid), "", uuid);
    });
    std::string text = app_.ui.tr("friends.removeHint");
    const size_t place = text.find("{name}");
    if (place != std::string::npos) text.replace(place, 6, found->name);
    app_.ui.set_text("dialog-text", text);
}

// Accepts, refuses, cancels or removes, then shows the result.
void Friends::change(const char* method, const std::string& path, const std::string& body, const std::string& uuid) {
    app_.ui.set_hidden("requests-message", true);
    app_.work([this, method, path, body, uuid, session = session()] {
        const net::Reply reply = net::request(method, net::kApi + path, storage::token(), body);
        // Not found: the other player was faster, the new list shows it.
        if (!reply.ok() && reply.status != 404) {
            app_.ui.post([this, uuid, reply, session] {
                if (session != this->session()) return;
                app_.ui.set_disabled("request:" + uuid, false);
                for (const char* id : {"requests-message", "friends-message"}) {
                    app_.ui.set_tr(id, error_of(reply));
                    app_.ui.set_hidden(id, false);
                }
            });
            return;
        }
        update();
    });
}

void Friends::refresh_text() {
    const auto online = std::count_if(friends_.begin(), friends_.end(), [](const Friend& one) { return one.status != "offline"; });
    app_.ui.set_text("online", std::to_string(online) + " " + app_.ui.tr("play.online"));
}

void Friends::show_head(const std::string& key, const std::string& uuid) {
    app_.ui.set(key + "/head", "src", "head-" + uuid);
    if (!heads_.emplace(uuid, "").second) return;
    app_.work([this, uuid] {
        const net::Reply head = net::request("GET", "https://mc-heads.net/avatar/" + escaped(uuid) + "/32");
        const bool shown = head.ok() && app_.ui.set_picture("head-" + uuid, head.body);
        app_.ui.post([this, uuid, shown, png = head.body] {
            if (!shown) {
                heads_.erase(uuid);
                return;
            }
            heads_[uuid] = png;
            app_.chat().tell_game_head(uuid);
        });
    });
}

std::string Friends::head(const std::string& uuid) const {
    const auto known = heads_.find(uuid);
    return known == heads_.end() ? "" : known->second;
}

void Friends::show() {
    husk::Window& ui = app_.ui;
    std::stable_sort(friends_.begin(), friends_.end(), [](const Friend& a, const Friend& b) {
        return order(a.status) != order(b.status) ? order(a.status) < order(b.status) : a.name < b.name;
    });
    refresh_text();
    ui.set_hidden("friends-message", true);
    const bool offline = app_.account().offline;
    ui.set_hidden("friends-hint", !offline && reachable_ && !friends_.empty());
    ui.set_tr("friends-hint", offline ? "friends.offlineAccount" : !reachable_ ? "maintenance.desc" : loaded_ ? "friends.empty" : "friends.loading");
    ui.set_disabled("add-friend", offline || !reachable_);
    ui.set_disabled("requests", offline);
    ui.clear("friends");
    for (const Friend& one : friends_) {
        const std::string key = "friend:" + one.uuid;
        if (!ui.add("friends", "friend", key)) continue;
        ui.set_text(key + "/name", one.name);
        ui.set(key + "/name", "opacity", one.status == "offline" ? "0.4" : "1");
        ui.set(key + "/dot", "background", one.status);
        ui.set(key + "/state", "tip", "friends." + one.status);
        ui.set_hidden(key + "/world", !app_.worlds().invited_by(one.uuid));
        show_head(key, one.uuid);
    }
    app_.chat().show_people();
}

void Friends::show_requests() {
    husk::Window& ui = app_.ui;
    app_.refresh_tray();
    ui.set_hidden("requests-badge", incoming_.empty());
    ui.set_text("requests-count", incoming_.size() > 9 ? "9+" : std::to_string(incoming_.size()));
    ui.set_hidden("requests-empty", !incoming_.empty() || !outgoing_.empty());
    ui.clear("requests-list");
    for (const auto* list : {&incoming_, &outgoing_}) {
        if (list->empty()) continue;
        const bool received = list == &incoming_;
        const std::string section = received ? "friends.received" : "friends.sent";
        if (ui.add("requests-list", "request-section", section)) ui.set_tr(section, section);
        for (const Friend& one : *list) {
            const std::string key = "request:" + one.uuid;
            if (!ui.add("requests-list", "request", key)) continue;
            ui.set_text(key + "/name", one.name);
            ui.set_hidden(key + "/accept", !received);
            show_head(key, one.uuid);
        }
    }
}
