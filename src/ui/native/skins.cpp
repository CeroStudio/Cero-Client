#include "app.hpp"
#include "desktop.hpp"
#include "net.hpp"

#include <algorithm>

namespace {

constexpr size_t kMaxFile = 1024 * 1024;
const std::string kSkins = net::kApi + "/api/library/skins";
const std::string kCape = net::kApi + "/api/cape";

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
        favorites_only_ = name == "favorites";
        capes_shown_ = name == "capes";
        fail("");
        show();
        if (capes_shown_) open_capes();
    });
    ui.on_row("click", "cape", [this](const std::string& cape, const std::string&) { wear_cape(cape == "none" ? "" : cape); });
    ui.on_click("wear", [this] { wear(); });
    ui.on_click("preview-star", [this] { toggle_favorite(); });
    ui.on_click("delete", [this] {
        app_.confirm("skins.deleteTitle", "skins.deleteHint", "skins.delete", [this] { remove(); });
    });
    ui.on_click("import", [this] { import(); });
    busy(false);
    show();
}

void Skins::refresh_text() {
    show_selected();
}

Skins::Skin* Skins::selected() {
    auto found = std::find_if(skins_.begin(), skins_.end(), [this](const Skin& skin) { return skin.id == selected_; });
    return found == skins_.end() ? nullptr : &*found;
}

void Skins::fail(const std::string& error) {
    if (error.empty()) app_.ui.set_text("skins-message", "");
    else app_.ui.set_tr("skins-message", error);
}

// Asks the server for the list, then for the pictures that are not here yet.
void Skins::open() {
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
                    app_.ui.post([this, id, png = file.body] { pictures_[id] = png; });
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
    const auto favorites = std::count_if(skins_.begin(), skins_.end(), [](const Skin& skin) { return skin.favorite; });
    ui.set_active("filter:all", !favorites_only_ && !capes_shown_);
    ui.set_active("filter:favorites", favorites_only_);
    ui.set_active("filter:capes", capes_shown_);
    ui.set_hidden("skins-list", capes_shown_);
    ui.set_hidden("capes-list", !capes_shown_);
    ui.set_hidden("import", capes_shown_);
    ui.set_text("count-all", std::to_string(skins_.size()));
    ui.set_text("count-favorites", std::to_string(favorites));
    ui.set_hidden("skins-empty", !loaded_ || capes_shown_ || (favorites_only_ ? favorites > 0 : !skins_.empty()));
    ui.set_tr("skins-empty", favorites_only_ && !skins_.empty() ? "skins.noFavorite" : "skins.empty");
    ui.clear("skins");
    for (const Skin& skin : skins_) {
        if (favorites_only_ && !skin.favorite) continue;
        const std::string key = "skin:" + skin.id;
        if (!ui.add("skins", "skin-card", key)) continue;
        ui.set(key + "/body", "src", "skin-" + skin.id);
        ui.set_text(key + "/name", skin.name);
        ui.set_hidden(key + "/star", !skin.favorite);
        ui.set_hidden(key + "/worn", !skin.worn);
        ui.set_active(key, skin.id == selected_);
    }
    show_selected();
}

// Without a selected skin, shows the one of the player.
void Skins::show_selected() {
    husk::Window& ui = app_.ui;
    const Skin* skin = selected();
    ui.set("preview", "src", skin ? "skin-" + skin->id : "player");
    ui.set_hidden("preview-star", !skin);
    ui.set_hidden("wear", !skin);
    ui.set_hidden("delete", !skin);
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

void Skins::wear() {
    const Skin* skin = selected();
    if (!skin) return;
    fail("");
    app_.ui.set_disabled("wear", true);
    app_.ui.set_tr("wear-text", "skins.wearing");
    app_.work([this, id = skin->id] {
        const net::Reply reply = net::request("POST", kSkins + "/" + id + "/apply", storage::token(), "{}");
        app_.ui.post([this, id, reply] {
            if (reply.ok()) {
                for (Skin& skin : skins_) skin.worn = skin.id == id;
                if (pictures_.count(id)) app_.set_player_skin(pictures_[id]);
            }
            show();
            if (!reply.ok()) fail(error_of(reply));
        });
    });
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

// --- Capes ---

void Skins::open_capes() {
    show_capes();
    app_.work([this] {
        const std::string token = storage::token();
        const net::Reply reply = token.empty() ? net::Reply{401, ""} : net::request("GET", kCape, token);
        app_.ui.post([this, reply] {
            if (!reply.ok()) return fail(error_of(reply));
            Json json = parse_json(reply.body);
            cape_ = text_of(json.get(), "cape");
            capes_.clear();
            const cJSON* item;
            cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "capes")) {
                // One that this launcher has no picture of comes with the next update.
                if (cJSON_IsString(item) && item->valuestring == std::string("ceroclient")) capes_.push_back(item->valuestring);
            }
            show_capes();
        });
    });
}

void Skins::show_capes() {
    husk::Window& ui = app_.ui;
    ui.clear("capes");
    if (capes_.empty()) return;
    std::vector<std::string> all = {""};
    all.insert(all.end(), capes_.begin(), capes_.end());
    for (const std::string& cape : all) {
        const std::string key = "cape:" + (cape.empty() ? "none" : cape);
        if (!ui.add("capes", "cape-card", key)) continue;
        if (cape.empty()) ui.set_tr(key + "/name", "skins.noCape");
        else ui.set_text(key + "/name", "CeroClient");
        if (!cape.empty()) ui.set(key + "/picture", "src", "cape-" + cape);
        ui.set_hidden(key + "/picture", cape.empty());
        ui.set_hidden(key + "/none", !cape.empty());
        ui.set_hidden(key + "/worn", cape.empty() || cape != cape_);
        ui.set_active(key, cape == cape_);
    }
}

void Skins::wear_cape(const std::string& cape) {
    if (cape == cape_) return;
    fail("");
    const std::string before = cape_;
    cape_ = cape;
    show_capes();
    app_.work([this, cape, before] {
        const net::Reply reply = net::request("POST", kCape, storage::token(), "{\"cape\":\"" + cape + "\"}");
        if (reply.ok()) return;
        app_.ui.post([this, cape, before, reply] {
            if (cape_ == cape) cape_ = before;
            show_capes();
            fail(error_of(reply));
        });
    });
}
