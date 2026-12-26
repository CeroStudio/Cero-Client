#include "app.hpp"
#include "net.hpp"

#include <algorithm>
#include <chrono>
#include <thread>

namespace {

constexpr auto kPeriod = std::chrono::seconds(30);

int order(const std::string& status) {
    return status == "ingame" ? 0 : status == "online" ? 1 : 2;
}

} // namespace

void Friends::start() {
    refresh_text();
    std::thread([this] {
        for (;;) {
            update();
            std::this_thread::sleep_for(kPeriod);
        }
    }).detach();
}

void Friends::update() {
    const std::string token = storage::token();
    const net::Reply reply = net::request("GET", net::kApi + "/api/friends", token);
    std::vector<Friend> friends;
    Json json = parse_json(reply.body);
    const cJSON* item;
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "friends")) {
        Friend one{text_of(item, "name"), text_of(item, "uuid"), text_of(item, "status")};
        if (one.status != "ingame" && one.status != "online") one.status = "offline";
        if (!one.uuid.empty()) friends.push_back(std::move(one));
    }
    std::stable_sort(friends.begin(), friends.end(), [](const Friend& a, const Friend& b) {
        return order(a.status) < order(b.status);
    });
    app_.ui.post([this, friends = std::move(friends), reachable = reply.ok()] {
        reachable_ = reachable;
        loaded_ = true;
        if (reachable) friends_ = friends;
        show();
    });
}

void Friends::refresh_text() {
    const auto online = std::count_if(friends_.begin(), friends_.end(), [](const Friend& one) { return one.status != "offline"; });
    app_.ui.set_text("online", std::to_string(online) + " " + app_.ui.tr("play.online"));
}

void Friends::show() {
    husk::Window& ui = app_.ui;
    refresh_text();
    ui.set_hidden("friends-hint", reachable_ && !friends_.empty());
    ui.set_tr("friends-hint", !reachable_ ? "maintenance.desc" : "friends.empty");
    ui.clear("friends");
    for (const Friend& one : friends_) {
        const std::string key = "friend:" + one.uuid;
        if (!ui.add("friends", "friend", key)) continue;
        ui.set_text(key + "/name", one.name);
        ui.set(key + "/dot", "background", one.status);
        ui.set(key + "/head", "src", "head-" + one.uuid);
        if (heads_[one.uuid]) continue;
        heads_[one.uuid] = true;
        app_.work([this, uuid = one.uuid] {
            const net::Reply head = net::request("GET", "https://mc-heads.net/avatar/" + uuid + "/32");
            if (head.ok()) app_.ui.set_picture("head-" + uuid, head.body);
        });
    }
}
