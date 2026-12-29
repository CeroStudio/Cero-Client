#include "app.hpp"
#include "desktop.hpp"
#include "net.hpp"
#include "socket.hpp"
#include "text.hpp"

#include <algorithm>
#include <cstdio>

extern "C" {
#include "../../../include/ipc/bridge.h"
}

namespace {

constexpr size_t kMaxFile = 1024 * 1024;
const std::string kSkins = net::kApi + "/api/library/skins";
const std::string kCape = net::kApi + "/api/cape";
const std::string kProfile = net::kMojang + "/minecraft/profile";
constexpr size_t kMaxHistory = 100;
constexpr std::chrono::seconds kMojangEvery(60); // it refuses those who ask too often
constexpr const char* kFront = "26";
constexpr const char* kBack = "205";

// It becomes a part of an address.
bool is_hash(const std::string& text) {
    return !text.empty() && text.size() <= 64 && text.find_first_not_of("0123456789abcdef") == std::string::npos;
}

// Text to show for a refusal of the server.
std::string error_of(const net::Reply& reply) {
    if (reply.status == 0) return "skins.error.offline";
    if (reply.status == 401) return "skins.error.session";
    const std::string error = text_of(parse_json(reply.body).get(), "error");
    if (error == "file_too_large") return "skins.error.size";
    if (error == "quota_exceeded") return "skins.error.quota";
    if (error == "invalid_skin" || error == "unsupported_type") return "skins.error.file";
    return "skins.error.generic";
}

// "my_skin.png" gives "my_skin".
std::string title(const std::string& name) {
    const size_t dot = name.rfind(".png");
    return dot != std::string::npos && dot + 4 == name.size() ? name.substr(0, dot) : name;
}

} // namespace

void Skins::start() {
    husk::Window& ui = app_.ui;
    ui.on_row("click", "skin", [this](const std::string& id, const std::string&) { select(id); });
    ui.on_row("click", "filter", [this](const std::string& name, const std::string&) {
        open_tab(name == "favorites" ? Tab::favorites : name == "history" ? Tab::history : name == "capes" ? Tab::capes : Tab::all);
    });
    ui.on_row("click", "old", [this](const std::string& hash, const std::string&) {
        selected_old_ = hash;
        show_history();
        show_selected();
    });
    ui.on_row("click", "cape", [this](const std::string& cape, const std::string&) { wear_cape(cape); });
    ui.on_click("wear", [this] {
        if (const Old* old = tab_ == Tab::history ? selected_old() : nullptr) wear_old(*old);
        else if (const Skin* skin = selected()) wear(skin->id);
    });
    ui.on_click("preview-star", [this] { toggle_favorite(); });
    ui.on_click("delete", [this] {
        app_.confirm("skins.deleteTitle", "skins.deleteHint", "skins.delete", [this] { remove(); });
    });
    ui.on_click("import", [this] { import(); });
    busy(false);
    show();
}

void Skins::refresh_text() {
    show_history();
    show_selected();
}

Skins::Skin* Skins::selected() {
    auto found = std::find_if(skins_.begin(), skins_.end(), [this](const Skin& skin) { return skin.id == selected_; });
    return found == skins_.end() ? nullptr : &*found;
}

void Skins::fail(const std::string& error) {
    error_ = error;
    tell_game();
    if (error.empty()) app_.ui.set_text("skins-message", "");
    else app_.ui.set_tr("skins-message", error);
}

const Skins::Old* Skins::selected_old() const {
    auto found = std::find_if(history_.begin(), history_.end(), [this](const Old& old) { return old.hash == selected_old_; });
    return found == history_.end() ? nullptr : &*found;
}

void Skins::open_tab(Tab tab) {
    if (tab == tab_) return;
    if ((tab == Tab::capes) != (tab_ == Tab::capes)) app_.ui.set("preview", "yaw", tab == Tab::capes ? kBack : kFront);
    tab_ = tab;
    fail("");
    show();
    if (tab == Tab::history) open_history();
    if (tab == Tab::capes) load_capes();
}

void Skins::follow_account() {
    if (owner_ != app_.account().uuid) {
        owner_ = app_.account().uuid;
        history_.clear();
        capes_.clear();
        mojang_capes_.clear();
        worn_ = {};
        history_loaded_ = false;
        mojang_asked_ = {};
        show_capes();
    }
    if (!app_.account().offline) load_capes();
}

// Asks the server for the list, then for the pictures that are not here yet.
void Skins::open() {
    follow_account();
    if (tab_ == Tab::history) open_history();
    app_.work([this] {
        const std::string token = storage::token();
        const net::Reply reply = token.empty() ? net::Reply{401, ""} : net::request("GET", kSkins, token);
        if (!reply.ok()) {
            app_.ui.post([this, error = error_of(reply)] { fail(error); });
            return;
        }
        std::vector<Skin> skins;
        Json json = parse_json(reply.body);
        const cJSON* item;
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "items")) {
            const cJSON* id = cJSON_GetObjectItemCaseSensitive(item, "id");
            if (!cJSON_IsNumber(id)) continue;
            Skin skin;
            skin.id = std::to_string(static_cast<long long>(id->valuedouble));
            skin.name = title(text_of(item, "name"));
            skin.slim = text_of(cJSON_GetObjectItemCaseSensitive(item, "metadata"), "variant") == "slim";
            skin.favorite = is_true(item, "is_favorite");
            skin.worn = is_true(item, "is_active");
            skins.push_back(std::move(skin));
        }
        app_.ui.post([this, skins = std::move(skins), token] {
            receive(skins);
            std::vector<std::string> missing;
            for (const Skin& skin : skins_)
                if (!pictures_.count(skin.id)) missing.push_back(skin.id);
            app_.work([this, missing, token] {
                for (const std::string& id : missing) {
                    const net::Reply file = net::request("GET", kSkins + "/" + id + "/file", token);
                    if (!file.ok() || !app_.ui.set_picture("skin-" + id, file.body)) continue;
                    app_.ui.post([this, id, png = file.body] {
                        pictures_[id] = png;
                        tell_game_picture("skin-" + id, png);
                    });
                }
            });
        });
    });
}

void Skins::receive(std::vector<Skin> skins) {
    skins_ = std::move(skins);
    loaded_ = true;
    fail("");
    if (!selected()) {
        auto worn = std::find_if(skins_.begin(), skins_.end(), [](const Skin& skin) { return skin.worn; });
        selected_ = worn == skins_.end() ? "" : worn->id;
    }
    show();
}

void Skins::show() {
    husk::Window& ui = app_.ui;
    const bool favorites_only = tab_ == Tab::favorites;
    const auto favorites = std::count_if(skins_.begin(), skins_.end(), [](const Skin& skin) { return skin.favorite; });
    ui.set_active("filter:all", tab_ == Tab::all);
    ui.set_active("filter:favorites", favorites_only);
    ui.set_active("filter:history", tab_ == Tab::history);
    ui.set_active("filter:capes", tab_ == Tab::capes);
    ui.set_hidden("skins-list", tab_ != Tab::all && !favorites_only);
    ui.set_hidden("history-list", tab_ != Tab::history);
    ui.set_hidden("capes-list", tab_ != Tab::capes);
    ui.set_hidden("import", tab_ == Tab::capes || tab_ == Tab::history);
    ui.set_text("count-all", std::to_string(skins_.size()));
    ui.set_text("count-favorites", std::to_string(favorites));
    if (tab_ == Tab::history) {
        ui.set_hidden("skins-empty", !history_loaded_ || !history_.empty());
        ui.set_tr("skins-empty", "skins.noHistory");
    } else {
        ui.set_hidden("skins-empty", !loaded_ || tab_ == Tab::capes || (favorites_only ? favorites > 0 : !skins_.empty()));
        ui.set_tr("skins-empty", favorites_only && !skins_.empty() ? "skins.noFavorite" : "skins.empty");
    }
    ui.clear("skins");
    for (const Skin& skin : skins_) {
        if (favorites_only && !skin.favorite) continue;
        const std::string key = "skin:" + skin.id;
        if (!ui.add("skins", "skin-card", key)) continue;
        ui.set(key + "/body", "src", "skin-" + skin.id);
        ui.set_text(key + "/name", skin.name);
        ui.set_hidden(key + "/star", !skin.favorite);
        ui.set_hidden(key + "/worn", !skin.worn);
        ui.set_active(key, skin.id == selected_);
    }
    show_history();
    show_selected();
    tell_game();
}

// Without a selected skin, and with the capes, shows the one of the player.
void Skins::show_selected() {
    husk::Window& ui = app_.ui;
    const Old* old = tab_ == Tab::history ? selected_old() : nullptr;
    const Skin* skin = tab_ == Tab::history || tab_ == Tab::capes ? nullptr : selected();
    ui.set("preview", "src", old ? "old-" + old->hash : skin ? "skin-" + skin->id : "player");
    ui.set_hidden("preview-star", !skin);
    ui.set_hidden("wear", !skin && !old);
    ui.set_hidden("delete", !skin);
    if (old) {
        ui.set_text("preview-name", date_of(*old));
        ui.set_tr("preview-type", old->slim ? "skins.slim" : "skins.classic");
        // What laby.net knows can be late: it can always be worn.
        ui.set_disabled("wear", false);
        ui.set_tr("wear-text", "skins.wear");
        return;
    }
    if (!skin) {
        ui.set_tr("preview-name", "skins.current");
        ui.set_text("preview-type", "");
        return;
    }
    ui.set_text("preview-name", skin->name);
    ui.set_tr("preview-type", skin->slim ? "skins.slim" : "skins.classic");
    ui.set_active("preview-star", skin->favorite);
    ui.set("preview-star-icon", "name", skin->favorite ? "star-full" : "star");
    ui.set_disabled("wear", skin->worn);
    ui.set_tr("wear-text", skin->worn ? "skins.worn" : "skins.wear");
}

void Skins::select(const std::string& id) {
    if (!selected_.empty()) app_.ui.set_active("skin:" + selected_, false);
    selected_ = id;
    app_.ui.set_active("skin:" + id, true);
    show_selected();
}

void Skins::busy(bool busy) {
    app_.ui.set_disabled("import", busy);
    app_.ui.set_tr("import-text", busy ? "skins.importing" : "skins.import");
}

void Skins::wearing(bool wearing) {
    wearing_ = wearing;
    if (!wearing) return;
    app_.ui.set_disabled("wear", true);
    app_.ui.set_tr("wear-text", "skins.wearing");
    fail("");
}

void Skins::wear(const std::string& id) {
    if (wearing_) return;
    wearing(true);
    app_.work([this, id] {
        const net::Reply reply = net::request("POST", kSkins + "/" + id + "/apply", storage::token(), "{}");
        app_.ui.post([this, id, reply] {
            wearing(false);
            if (reply.ok()) worn(id, "", pictures_.count(id) ? pictures_[id] : "");
            show();
            if (!reply.ok()) fail(error_of(reply));
        });
    });
}

void Skins::worn(const std::string& id, const std::string& old, const std::string& png) {
    for (Skin& skin : skins_) skin.worn = skin.id == id;
    for (Old& one : history_) one.worn = one.hash == old;
    if (png.empty()) return;
    app_.set_player_skin(png);
    if (!game_) return;
    const auto skin = std::find_if(skins_.begin(), skins_.end(), [&](const Skin& one) { return one.id == id; });
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "worn_skin");
    cJSON_AddBoolToObject(json.get(), "slim", skin != skins_.end() && skin->slim);
    cJSON_AddStringToObject(json.get(), "data", net::base64(png).c_str());
    bridge_send_to_game(print_json(json).c_str());
}

void Skins::toggle_favorite() {
    Skin* skin = selected();
    if (!skin) return;
    skin->favorite = !skin->favorite;
    fail("");
    show();
    app_.work([this, id = skin->id, favorite = skin->favorite] {
        const std::string change = std::string("{\"is_favorite\":") + (favorite ? "true}" : "false}");
        const net::Reply reply = net::request("PATCH", kSkins + "/" + id, storage::token(), change);
        if (reply.ok()) return;
        app_.ui.post([this, id, favorite, reply] {
            for (Skin& skin : skins_)
                if (skin.id == id) skin.favorite = !favorite;
            show();
            fail(error_of(reply));
        });
    });
}

void Skins::remove() {
    const Skin* skin = selected();
    if (!skin) return;
    fail("");
    app_.work([this, id = skin->id] {
        const net::Reply reply = net::request("DELETE", kSkins + "/" + id, storage::token());
        app_.ui.post([this, id, reply] {
            if (!reply.ok()) return fail(error_of(reply));
            skins_.erase(std::remove_if(skins_.begin(), skins_.end(), [&](const Skin& skin) { return skin.id == id; }), skins_.end());
            pictures_.erase(id);
            app_.ui.set_picture("skin-" + id, "");
            if (selected_ == id) selected_.clear();
            receive(std::move(skins_));
        });
    });
}

void Skins::import() {
    fail("");
    desktop::pick_file(app_.ui.tr("skins.choose"), {{"png"}, "\"public.png\""}, kMaxFile, [this](desktop::PickedFile file) {
        if (file.no_picker || file.too_big) {
            app_.ui.post([this, error = file.no_picker ? "files.noPicker" : "skins.error.size"] { fail(error); });
            return;
        }
        app_.ui.post([this, file = std::move(file)] {
            busy(true);
            app_.work([this, file] {
                const net::Reply reply = net::upload(kSkins, storage::token(), file.name, file.content);
                app_.ui.post([this, reply] {
                    busy(false);
                    if (reply.ok()) open();
                    else fail(error_of(reply));
                });
            });
        });
    });
}

// --- Old skins ---

// Only asked by a player who looks at them: laby.net learns who asks.
void Skins::open_history() {
    if (history_loaded_ || history_asked_) return;
    std::string uuid = app_.account().uuid;
    uuid.erase(std::remove(uuid.begin(), uuid.end(), '-'), uuid.end());
    if (!is_hash(uuid)) return;
    history_asked_ = true;
    app_.work([this, uuid, owner = owner_] {
        const net::Reply reply = net::request("GET", net::kLaby + "/api/v3/user/" + uuid + "/textures");
        std::vector<Old> history;
        Json json = parse_json(reply.body);
        const cJSON* item;
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "SKIN")) {
            Old old;
            old.hash = text_of(item, "image_hash");
            old.day = text_of(item, "last_seen_at").substr(0, 10);
            old.slim = is_true(item, "slim_skin");
            old.worn = is_true(item, "active");
            if (is_hash(old.hash)) history.push_back(std::move(old));
        }
        // The dates are written from the year to the day.
        std::stable_sort(history.begin(), history.end(), [](const Old& a, const Old& b) { return a.day > b.day; });
        if (history.size() > kMaxHistory) history.resize(kMaxHistory);
        // 404: a player that it has never seen.
        const bool ok = reply.status == 404 || (reply.ok() && json);
        app_.ui.post([this, ok, history = std::move(history), owner] {
            history_asked_ = false;
            if (owner != owner_) {
                if (tab_ == Tab::history) open_history();
                return;
            }
            if (!ok) {
                if (tab_ == Tab::history || game_history_) fail("skins.error.history");
                return;
            }
            history_ = history;
            history_loaded_ = true;
            show();
            std::vector<std::string> missing;
            for (const Old& old : history_)
                if (!pictures_.count("old-" + old.hash)) missing.push_back("old-" + old.hash);
            app_.work([this, missing] {
                for (const std::string& name : missing) {
                    const net::Reply file = net::request("GET", net::kLaby + "/texture/" + name.substr(4) + ".png");
                    if (!file.ok() || !app_.ui.set_picture(name, file.body)) continue;
                    app_.ui.post([this, name, png = file.body] {
                        pictures_[name] = png;
                        tell_game_picture(name, png);
                    });
                }
            });
        });
    });
}

std::string Skins::date_of(const Old& old) const {
    int year = 0, month = 0, day = 0;
    if (std::sscanf(old.day.c_str(), "%4d-%2d-%2d", &year, &month, &day) != 3) return "?";
    std::tm time = {};
    time.tm_year = year - 1900;
    time.tm_mon = std::clamp(month, 1, 12) - 1;
    time.tm_mday = std::clamp(day, 1, 31);
    return written_date(app_.ui, time);
}

void Skins::show_history() {
    husk::Window& ui = app_.ui;
    ui.clear("history");
    if (tab_ != Tab::history) return;
    for (const Old& old : history_) {
        const std::string key = "old:" + old.hash;
        if (!ui.add("history", "old-card", key)) continue;
        ui.set(key + "/body", "src", "old-" + old.hash);
        ui.set_text(key + "/name", date_of(old));
        ui.set_hidden(key + "/worn", !old.worn);
        ui.set_active(key, old.hash == selected_old_);
    }
}

// It goes in the library first, if it is not there: the server gives it to Mojang from there.
void Skins::wear_old(const Old& old) {
    const auto picture = pictures_.find("old-" + old.hash);
    if (wearing_ || picture == pictures_.end()) return;
    std::string known;
    for (const Skin& skin : skins_)
        if (pictures_.count(skin.id) && pictures_[skin.id] == picture->second) known = skin.id;
    wearing(true);
    app_.work([this, old, known, png = picture->second] {
        const std::string token = storage::token();
        std::string id = known;
        net::Reply reply;
        if (id.empty()) {
            reply = net::upload(kSkins + "?variant=" + (old.slim ? "slim" : "classic"), token, old.day + ".png", png);
            const Json json = parse_json(reply.body);
            const cJSON* number = cJSON_GetObjectItemCaseSensitive(cJSON_GetObjectItemCaseSensitive(json.get(), "item"), "id");
            if (reply.ok() && cJSON_IsNumber(number)) id = std::to_string(static_cast<long long>(number->valuedouble));
        }
        const bool added = known.empty() && !id.empty() && app_.ui.set_picture("skin-" + id, png);
        if (!id.empty()) reply = net::request("POST", kSkins + "/" + id + "/apply", token, "{}");
        app_.ui.post([this, old, id, png, reply, added] {
            if (added) {
                Skin skin;
                skin.id = id;
                skin.name = old.day;
                skin.slim = old.slim;
                skins_.insert(skins_.begin(), skin);
                pictures_[id] = png;
            }
            wearing(false);
            const bool ok = reply.ok() && !id.empty();
            if (ok) worn(id, old.hash, png);
            show();
            if (!ok) fail(error_of(reply));
        });
    });
}

// --- Capes ---

// Those of CeroClient, then those that the account has at Mojang.
void Skins::load_capes() {
    if (cape_busy_) return;
    const auto now = std::chrono::steady_clock::now();
    const bool ask_mojang = mojang_asked_ == std::chrono::steady_clock::time_point() || now - mojang_asked_ > kMojangEvery;
    if (ask_mojang) mojang_asked_ = now;
    cape_busy_ = true;
    app_.work([this, ask_mojang, owner = owner_] {
        const std::string token = storage::token();
        const net::Reply none{401, ""};
        const net::Reply cero = token.empty() ? none : net::request("GET", kCape, token);
        const net::Reply mojang = !ask_mojang ? net::Reply{} : token.empty() ? none : net::request("GET", kProfile, token);
        std::vector<Cape> capes;
        std::string active;
        std::map<std::string, std::string> pictures;
        const Json profile = parse_json(mojang.body);
        const cJSON* item;
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(profile.get(), "capes")) {
            const std::string url = text_of(item, "url");
            const std::string hash = url.substr(url.rfind('/') + 1);
            Cape cape{text_of(item, "id"), text_of(item, "alias")};
            if (cape.id.empty() || cape.id.find_first_not_of("0123456789abcdefABCDEF-") != std::string::npos || !is_hash(hash)) continue;
            if (text_of(item, "state") == "ACTIVE") active = cape.id;
            const net::Reply file = net::request("GET", net::kTextures + "/texture/" + hash);
            if (file.ok() && app_.ui.set_picture("cape-" + cape.id, file.body)) pictures["cape-" + cape.id] = file.body;
            capes.push_back(std::move(cape));
        }
        app_.ui.post([this, cero, mojang, ask_mojang, capes = std::move(capes), pictures = std::move(pictures), active, owner] {
            cape_busy_ = false;
            if (owner != owner_) return load_capes();
            if (cero.ok()) {
                Json json = parse_json(cero.body);
                worn_.cero = text_of(json.get(), "cape");
                capes_.clear();
                const cJSON* item;
                cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "capes")) {
                    // One that this launcher has no picture of comes with the next update.
                    if (cJSON_IsString(item) && item->valuestring == std::string("ceroclient")) capes_.push_back({"ceroclient", "CeroClient"});
                }
            }
            if (mojang.ok()) {
                worn_.mojang = active;
                mojang_capes_ = capes;
                for (const auto& [name, png] : pictures) pictures_[name] = png;
            } else if (ask_mojang) {
                mojang_asked_ = {};
            }
            show_capes();
            // Without an answer, the last known one stays.
            if (cero.ok() && (mojang.ok() || !ask_mojang || !worn_.cero.empty())) show_worn_cape();
            if (tab_ != Tab::capes && !game_page_) return;
            if (!cero.ok()) fail(error_of(cero));
            else if (ask_mojang && !mojang.ok()) fail(mojang.status == 401 ? "skins.error.session" : "skins.error.mojang");
        });
    });
}

void Skins::show_capes() {
    husk::Window& ui = app_.ui;
    const std::string& shown = worn_.shown();
    ui.set("preview", "cape", shown.empty() ? "" : "cape-" + shown);
    tell_game();
    ui.clear("capes");
    if (capes_.empty() && mojang_capes_.empty()) return;
    std::vector<Cape> all = {{"", ""}};
    all.insert(all.end(), capes_.begin(), capes_.end());
    all.insert(all.end(), mojang_capes_.begin(), mojang_capes_.end());
    for (const Cape& cape : all) {
        const bool none = cape.id.empty();
        const std::string key = "cape:" + (none ? "none" : cape.id);
        if (!ui.add("capes", "cape-card", key)) continue;
        if (none) ui.set_tr(key + "/name", "skins.noCape");
        else ui.set_text(key + "/name", cape.name);
        if (!none) ui.set(key + "/picture", "src", "cape-" + cape.id);
        ui.set_hidden(key + "/picture", none);
        ui.set_hidden(key + "/none", !none);
        ui.set_hidden(key + "/worn", none || cape.id != shown);
        ui.set_active(key, cape.id == shown);
    }
}

// On the player of the first page. Kept for the next start.
void Skins::show_worn_cape() {
    if (owner_ != app_.account().uuid) return; // signed out since
    const std::string& shown = worn_.shown();
    const auto picture = pictures_.find("cape-" + shown);
    std::string png;
    if (shown == "ceroclient") read_asset("ui/img/cape-ceroclient.png", png);
    else if (picture != pictures_.end()) png = picture->second;
    else if (!shown.empty()) return;
    app_.set_player_cape(png);
}

// Only one is chosen. With one of CeroClient, the other players still see the one of Mojang.
void Skins::wear_cape(const std::string& id) {
    if (cape_busy_) return;
    const bool ours = std::any_of(capes_.begin(), capes_.end(), [&](const Cape& cape) { return cape.id == id; });
    const Worn before = worn_;
    Worn wanted;
    if (ours) wanted = {id, before.mojang};
    else if (id != "none") wanted = {"", id};
    if (wanted.cero == before.cero && wanted.mojang == before.mojang) return;
    fail("");
    cape_busy_ = true;
    worn_ = wanted;
    show_capes();
    app_.work([this, before, wanted] {
        const std::string token = storage::token();
        const std::string active = kProfile + "/capes/active";
        Worn done = before;
        std::string error;
        if (wanted.mojang != before.mojang) {
            const net::Reply reply = wanted.mojang.empty() ? net::request("DELETE", active, token)
                                                           : net::request("PUT", active, token, "{\"capeId\":\"" + wanted.mojang + "\"}");
            if (reply.ok()) done.mojang = wanted.mojang;
            else error = reply.status == 401 ? "skins.error.session" : "skins.error.mojang";
        }
        if (error.empty() && wanted.cero != before.cero) {
            const net::Reply reply = net::request("POST", kCape, token, "{\"cape\":\"" + wanted.cero + "\"}");
            if (reply.ok()) done.cero = wanted.cero;
            else error = error_of(reply);
        }
        app_.ui.post([this, done, error] {
            cape_busy_ = false;
            worn_ = done;
            show_capes();
            show_worn_cape();
            tell_game_cape();
            if (!error.empty()) fail(error);
        });
    });
}

// --- For the game ---

void Skins::from_game(const std::string& request) {
    if (request.empty()) {
        game_ = game_page_ = game_history_ = false;
        told_.clear();
        return;
    }
    const Json json = parse_json(request);
    const std::string type = text_of(json.get(), "type"), id = text_of(json.get(), "id");
    if (type == "hello") {
        game_ = true;
        game_page_ = game_history_ = false;
        told_.clear();
    } else if (type == "wardrobe") {
        game_page_ = true;
        open();
        tell_game();
    } else if (type == "wardrobe_previous") {
        game_history_ = true;
        open_history();
        tell_game();
    } else if (type == "wear_skin") {
        if (std::any_of(skins_.begin(), skins_.end(), [&](const Skin& skin) { return skin.id == id; })) wear(id);
        tell_game();
    } else if (type == "wear_old") {
        const auto old = std::find_if(history_.begin(), history_.end(), [&](const Old& one) { return one.hash == id; });
        if (old != history_.end()) wear_old(Old(*old));
        tell_game();
    } else if (type == "wear_cape") {
        const auto has = [&](const std::vector<Cape>& capes) { return std::any_of(capes.begin(), capes.end(), [&](const Cape& cape) { return cape.id == id; }); };
        if (id == "none" || has(capes_) || has(mojang_capes_)) wear_cape(id);
        tell_game();
    }
}

// Everything but the pictures, which are only given once.
void Skins::tell_game() {
    if (!game_ || !game_page_) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "wardrobe");
    cJSON_AddBoolToObject(json.get(), "loaded", loaded_);
    cJSON_AddBoolToObject(json.get(), "previous_loaded", history_loaded_);
    cJSON_AddBoolToObject(json.get(), "busy", wearing_ || cape_busy_);
    cJSON_AddStringToObject(json.get(), "error", error_.empty() ? "" : app_.ui.tr(error_).c_str());
    const auto add = [](cJSON* list, const std::string& id, const std::string& name, bool slim, bool worn) {
        cJSON* item = cJSON_CreateObject();
        cJSON_AddStringToObject(item, "id", id.c_str());
        cJSON_AddStringToObject(item, "name", name.c_str());
        cJSON_AddBoolToObject(item, "slim", slim);
        cJSON_AddBoolToObject(item, "worn", worn);
        cJSON_AddItemToArray(list, item);
    };
    cJSON* skins = cJSON_AddArrayToObject(json.get(), "skins");
    for (const Skin& skin : skins_) add(skins, skin.id, skin.name, skin.slim, skin.worn);
    cJSON* previous = cJSON_AddArrayToObject(json.get(), "previous");
    if (game_history_)
        for (const Old& old : history_) add(previous, old.hash, date_of(old), old.slim, old.worn);
    cJSON* capes = cJSON_AddArrayToObject(json.get(), "capes");
    for (const auto* list : {&capes_, &mojang_capes_})
        for (const Cape& cape : *list) add(capes, cape.id, cape.name, false, cape.id == worn_.shown());
    bridge_send_to_game(print_json(json).c_str());

    std::string player;
    if (storage::read(storage::path("skin.png"), player)) tell_game_picture("player", player);
    const auto tell = [this](const std::string& name, const std::string& key) {
        const auto picture = pictures_.find(key);
        if (picture != pictures_.end()) tell_game_picture(name, picture->second);
    };
    for (const Skin& skin : skins_) tell("skin-" + skin.id, skin.id);
    if (game_history_)
        for (const Old& old : history_) tell("old-" + old.hash, "old-" + old.hash);
    for (const Cape& cape : mojang_capes_) tell("cape-" + cape.id, "cape-" + cape.id);
}

void Skins::tell_game_picture(const std::string& name, const std::string& png) {
    if (!game_ || !game_page_) return;
    std::string& told = told_[name];
    if (told == png) return;
    told = png;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "picture");
    cJSON_AddStringToObject(json.get(), "id", name.c_str());
    cJSON_AddStringToObject(json.get(), "data", net::base64(png).c_str());
    bridge_send_to_game(print_json(json).c_str());
}

// The game only asks Mojang when it starts.
void Skins::tell_game_cape() {
    if (!game_) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "worn_cape");
    cJSON_AddStringToObject(json.get(), "id", worn_.shown().c_str());
    const auto picture = pictures_.find("cape-" + worn_.shown());
    if (worn_.cero.empty() && picture != pictures_.end()) cJSON_AddStringToObject(json.get(), "data", net::base64(picture->second).c_str());
    bridge_send_to_game(print_json(json).c_str());
}
