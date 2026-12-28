#include "app.hpp"
#include "net.hpp"
#include "text.hpp"
#include "tunnel.hpp"

#include <thread>

extern "C" {
#include "../../../include/ipc/bridge.h"
}

namespace {

// Text to show for a refusal of the server.
std::string error_of(const net::Reply& reply) {
    if (reply.status == 0) return "skins.error.offline";
    if (reply.status == 401) return "skins.error.session";
    const std::string error = text_of(parse_json(reply.body).get(), "error");
    return error == "friend_offline" || error == "not_friends" ? "friends.world.offline" : "skins.error.generic";
}

void tell_game(const char* type, const std::string& uuid, const char* key, const std::string& value, const std::string& name = "") {
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", type);
    cJSON_AddStringToObject(json.get(), "uuid", uuid.c_str());
    cJSON_AddStringToObject(json.get(), key, value.c_str());
    cJSON_AddStringToObject(json.get(), "name", name.c_str());
    bridge_send_to_game(print_json(json).c_str());
}

} // namespace

void Worlds::bind() {
    app_.ui.on_click("world-later", [this] { app_.ui.set_hidden("world-invite", true); });
    app_.ui.on_click("world-join", [this] { launch(); });
}

void Worlds::sign_out() {
    invitations_.clear();
    joining_.clear();
    port_ = 0;
    stop(hosting_);
    stop(visiting_);
    app_.ui.set_hidden("world-invite", true);
}

void Worlds::stop(net::Wanted& wanted) {
    if (wanted) *wanted = false;
    wanted.reset();
}

// --- From the server ---

void Worlds::receive(const std::string& event) {
    Json json = parse_json(event);
    const std::string type = text_of(json.get(), "type");
    const cJSON* from = cJSON_GetObjectItemCaseSensitive(json.get(), "from");
    if (type == "world_invite") {
        const std::string uuid = text_of(from, "uuid"), version = text_of(json.get(), "version");
        if (uuid.empty() || version.empty()) return;
        const Invitation& invitation = invitations_[uuid] = {text_of(from, "username"), version};
        if (game_) tell_game("invitation", uuid, "version", version, invitation.name);
        else {
            open(uuid);
            app_.notifications().show("world:" + uuid, uuid, filled(app_.ui.tr("friends.world.title"), "{name}", invitation.name),
                                      "Minecraft " + version, "friends.world.join");
        }
        app_.friends().refresh();
    } else if (type == "world_closed") {
        const std::string uuid = text_of(json.get(), "from");
        invitations_.erase(uuid);
        app_.notifications().remove("world:" + uuid);
        if (joining_ == uuid) joining_.clear();
        if (shown_ == uuid) app_.ui.set_hidden("world-invite", true);
        if (visited_ == uuid) stop(visiting_);
        if (game_) tell_game("invitation", uuid, "version", "");
        app_.friends().refresh();
    } else if (type == "world_join" && port_ && hosting_) {
        const std::string id = text_of(json.get(), "id");
        app_.work([id, port = port_, wanted = hosting_] {
            net::carry(net::connect_here(port), "/relay?id=" + net::escaped(id), storage::token(), wanted);
        });
    }
}

// --- In the launcher ---

void Worlds::open(const std::string& uuid) {
    auto found = invitations_.find(uuid);
    if (found == invitations_.end()) return;
    shown_ = uuid;
    husk::Window& ui = app_.ui;
    ui.set_text("world-title", filled(ui.tr("friends.world.title"), "{name}", found->second.name));
    ui.set_text("world-text", "Minecraft " + found->second.version);
    ui.set_hidden("world-invite", false);
}

void Worlds::accept(const std::string& uuid) {
    open(uuid);
    if (invited_by(uuid)) launch();
}

void Worlds::launch() {
    auto found = invitations_.find(shown_);
    if (found == invitations_.end()) return app_.ui.set_hidden("world-invite", true);
    if (!app_.play().launch(found->second.version))
        return app_.ui.set_text("world-text", filled(app_.ui.tr("friends.world.version"), "{version}", found->second.version));
    joining_ = shown_;
    app_.ui.set_hidden("world-invite", true);
    app_.show_page("play");
}

// --- From the game ---

void Worlds::from_game(const std::string& request) {
    if (request.empty()) {
        game_ = false;
        stop(visiting_);
        close();
        return;
    }
    Json json = parse_json(request);
    const std::string type = text_of(json.get(), "type"), uuid = text_of(json.get(), "uuid");
    if (type == "hello") {
        game_ = true;
        app_.ui.set_hidden("world-invite", true);
        for (const auto& one : invitations_)
            if (one.first != joining_) tell_game("invitation", one.first, "version", one.second.version, one.second.name);
        if (!joining_.empty()) join(joining_);
        joining_.clear();
    } else if (type == "invite") {
        const cJSON* port = cJSON_GetObjectItemCaseSensitive(json.get(), "port");
        if (cJSON_IsNumber(port) && port->valueint > 0 && port->valueint < 65536) invite(uuid, text_of(json.get(), "version"), port->valueint);
    } else if (type == "join") {
        join(uuid);
    } else if (type == "world_closed") {
        close();
    }
}

void Worlds::invite(const std::string& uuid, const std::string& version, int port) {
    // Those who are already there keep their connection: a new port only means that the game opened it again.
    port_ = port;
    if (!hosting_) hosting_ = std::make_shared<std::atomic<bool>>(true);
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "to", uuid.c_str());
    cJSON_AddStringToObject(json.get(), "version", version.c_str());
    app_.work([this, uuid, body = print_json(json)] {
        const net::Reply reply = net::request("POST", net::kApi + "/api/worlds/invite", storage::token(), body);
        app_.ui.post([this, uuid, reply] {
            if (game_) tell_game("invited", uuid, "error", reply.ok() ? "" : app_.ui.tr(error_of(reply)));
        });
    });
}

void Worlds::join(const std::string& uuid) {
    auto found = invitations_.find(uuid);
    if (found == invitations_.end()) return;
    stop(visiting_);
    visiting_ = std::make_shared<std::atomic<bool>>(true);
    visited_ = uuid;
    const int port = net::listen_here("/relay?host=" + net::escaped(uuid), [] { return storage::token(); }, visiting_);
    if (port) tell_game("connect", uuid, "address", "127.0.0.1:" + std::to_string(port));
}

// The player left the world, or the game.
void Worlds::close() {
    if (!port_) return;
    port_ = 0;
    stop(hosting_);
    app_.work([] { net::request("POST", net::kApi + "/api/worlds/close", storage::token(), "{}"); });
}
