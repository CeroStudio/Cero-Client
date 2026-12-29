#include "app.hpp"
#include "desktop.hpp"
#include "net.hpp"
#include "socket.hpp"
#include "text.hpp"

#include <algorithm>
#include <cmath>
#include <filesystem>

extern "C" {
#include "../../../include/ipc/bridge.h"
}

namespace {

constexpr int kPage = 50;
constexpr size_t kMaxFile = 25 * 1024 * 1024;
constexpr int kGamePicture = 1280;
constexpr size_t kMaxUploads = 8;
// Pictures are kept in memory at the size of the messages, for a screen with a scale of 2.
constexpr unsigned kThumbnail = 480, kSmall = 128, kFull = 2400;
constexpr size_t kMaxPictures = 60;

struct Type {
    const char *extension, *mime;
};
// What the server accepts. Several types can have the same extension.
constexpr Type kTypes[] = {
    {"png", "image/png"},     {"jpg", "image/jpeg"},      {"jpeg", "image/jpeg"},     {"gif", "image/gif"},
    {"webp", "image/webp"},   {"bmp", "image/bmp"},       {"mp3", "audio/mpeg"},      {"mp3", "audio/mp3"},
    {"ogg", "audio/ogg"},     {"wav", "audio/wav"},       {"wav", "audio/x-wav"},     {"m4a", "audio/mp4"},
    {"m4a", "audio/x-m4a"},   {"aac", "audio/aac"},       {"mp4", "video/mp4"},       {"webm", "video/webm"},
    {"webm", "audio/webm"},   {"ogv", "video/ogg"},       {"mov", "video/quicktime"}, {"mkv", "video/x-matroska"},
};

std::string mime_of(const std::string& name) {
    std::string extension = name.substr(name.rfind('.') + 1);
    for (char& c : extension) c = c >= 'A' && c <= 'Z' ? static_cast<char>(c + 32) : c;
    for (const Type& type : kTypes)
        if (extension == type.extension) return type.mime;
    return "";
}

std::string extension_of(const std::string& mime) {
    for (const Type& type : kTypes)
        if (mime == type.mime) return type.extension;
    return "";
}

double number_of(const cJSON* object, const char* key) {
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(object, key);
    return cJSON_IsNumber(item) ? item->valuedouble : 0;
}

std::string id_text(double id) { return std::to_string(static_cast<long long>(id)); }

std::string error_of(const net::Reply& reply) {
    if (reply.status == 0) return "skins.error.offline";
    if (reply.status == 401) return "skins.error.session";
    if (reply.status == 429) return "chat.error.fast";
    const std::string error = text_of(parse_json(reply.body).get(), "error");
    if (error == "not_friends") return "chat.error.friends";
    if (error == "content_length") return "chat.error.long";
    if (error == "file_too_large") return "chat.error.size";
    if (error == "quota_exceeded") return "chat.error.quota";
    if (error == "unsupported_type") return "chat.error.type";
    return "skins.error.generic";
}

std::string file_url(const std::string& id) { return net::kApi + "/api/uploads/" + net::escaped(id); }

} // namespace

void Chat::bind() {
    husk::Window& ui = app_.ui;
    ui.on_row("click", "chat-with", [this](const std::string& uuid, const std::string&) { open(uuid); });
    ui.on_click("chat-send", [this] { send(); });
    ui.on("submit", "chat-input", [this](const std::string&) { send(); });
    ui.on("change", "chat-input", [this](const std::string&) { fail(""); });
    ui.on_click("chat-attach", [this] { pick(); });
    ui.on("top", "chat-messages", [this](const std::string&) {
        if (!open_.empty() && !opened()->complete) load(open_, true);
    });
    ui.on_row("click", "message", [this](const std::string& id, const std::string& part) {
        if (part == "edit") return edit(id);
        for (const Message& message : opened()->messages) {
            if (id_text(message.id) != id) continue;
            if (part == "copy") app_.ui.copy(message.text);
            if (part == "remove")
                app_.confirm("chat.deleteTitle", "chat.deleteHint", "skins.delete", [this, id = message.id] { remove(id); });
            return;
        }
    });
    ui.on_row("submit", "message", [this](const std::string&, const std::string&) { save(app_.ui.value("message:" + editing_ + "/field")); });
    ui.on_row("click", "attachment", [this](const std::string& id, const std::string&) {
        for (const Message& message : opened()->messages)
            for (const File& file : message.files) {
                if (file.id != id) continue;
                auto picture = pictures_.find(id);
                if (picture != pictures_.end() && picture->second) return view(file);
                return open_file(file);
            }
    });
    ui.on_row("click", "upload", [this](const std::string& number, const std::string&) {
        auto& uploads = opened()->uploads;
        auto found = std::find_if(uploads.begin(), uploads.end(), [&](const Upload& one) { return std::to_string(one.number) == number; });
        if (found == uploads.end()) return;
        *found->wanted = false;
        app_.ui.set_picture("upload-" + number, "");
        uploads.erase(found);
        show_uploads();
    });
    for (const char* id : {"chat-view", "chat-view-close"}) ui.on_click(id, [this] { cancel(); });
    // The files opened last time.
    std::error_code ignored;
    std::filesystem::remove_all(storage::path("opened"), ignored);
}

void Chat::sign_out() {
    ++session_;
    for (auto& [uuid, conversation] : conversations_)
        for (const Upload& one : conversation.uploads) {
            *one.wanted = false;
            app_.ui.set_picture("upload-" + std::to_string(one.number), "");
        }
    for (const auto& [id, shown] : pictures_)
        if (shown) app_.ui.set_picture("chat:" + id, "");
    conversations_.clear();
    pictures_.clear();
    loading_picture_ = false;
    open_.clear();
    game_open_.clear();
    editing_.clear();
    cancel();
    app_.ui.clear("chat-messages");
    app_.ui.set("chat-input", "value", "");
    app_.ui.set_hidden("chat-quota-line", true);
    fail("");
    show_header();
    show_uploads();
    show_unread();
}

// --- Server ---

void Chat::ask(std::function<net::Reply(const std::string&)> question, Answer then) {
    app_.work([this, session = session_, question = std::move(question), then = std::move(then)] {
        const std::string token = storage::token();
        const net::Reply reply = token.empty() ? net::Reply{401, ""} : question(token);
        app_.ui.post([this, session, reply, then] {
            if (session == session_) then(reply);
        });
    });
}

void Chat::ask(const char* method, const std::string& path, const std::string& body, Answer then) {
    ask([method, path, body](const std::string& token) { return net::request(method, net::kApi + path, token, body); }, std::move(then));
}

Chat::Conversation* Chat::opened() { return &conversations_[open_]; }

bool Chat::looking() const { return !open_.empty() && app_.sees("message"); }

Chat::Message Chat::read(const cJSON* json, const std::string& other) {
    Message message;
    message.id = number_of(json, "id");
    message.sent = number_of(json, "sent_at");
    message.edited = number_of(json, "edited_at") > 0;
    message.mine = text_of(json, "from_uuid") != other;
    message.text = text_of(json, "content");
    const cJSON* item;
    cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json, "attachments")) {
        // Only the name: the token never goes to an address that comes from a message.
        const std::string url = text_of(item, "url");
        File file{url.substr(url.rfind('/') + 1), text_of(item, "name"), text_of(item, "mime"), text_of(item, "kind"), number_of(item, "size")};
        if (!file.id.empty()) message.files.push_back(std::move(file));
    }
    return message;
}

bool Chat::put(Conversation& conversation, Message message) {
    auto& all = conversation.messages;
    auto place = std::lower_bound(all.begin(), all.end(), message.id, [](const Message& one, double id) { return one.id < id; });
    if (place != all.end() && place->id == message.id) {
        *place = std::move(message);
        return false;
    }
    const bool last = place == all.end();
    all.insert(place, std::move(message));
    return last;
}

void Chat::refresh() {
    for (auto& [uuid, conversation] : conversations_) conversation.loaded = false;
    // They can be asked again.
    for (auto one = pictures_.begin(); one != pictures_.end();) one = one->second ? std::next(one) : pictures_.erase(one);
    ask("GET", "/api/messages/unread/count", "", [this](const net::Reply& reply) {
        if (!reply.ok()) return;
        for (auto& [uuid, conversation] : conversations_) conversation.unread = 0;
        Json json = parse_json(reply.body);
        const cJSON* item;
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "unread")) {
            const std::string uuid = text_of(item, "from_uuid");
            if (!uuid.empty()) conversations_[uuid].unread = static_cast<int>(number_of(item, "count"));
        }
        if (looking()) opened()->unread = 0;
        if (!game_open_.empty()) conversations_[game_open_].unread = 0;
        show_people();
    });
    ask("GET", "/api/uploads/quota", "", [this](const net::Reply& reply) {
        if (reply.ok()) show_quota(parse_json(reply.body).get());
    });
    look();
    if (!game_open_.empty()) load(game_open_, false);
}

void Chat::receive(const std::string& event) {
    Json json = parse_json(event);
    const std::string type = text_of(json.get(), "type");
    if (type == "message_deleted") return forget(number_of(json.get(), "id"));
    const cJSON* item = cJSON_GetObjectItemCaseSensitive(json.get(), "message");
    const std::string uuid = text_of(item, "from_uuid");
    if (uuid.empty()) return;
    Message message = read(item, uuid);
    if (type == "message_edited") {
        auto known = conversations_.find(uuid);
        if (known == conversations_.end()) return;
        const auto& all = known->second.messages;
        if (std::none_of(all.begin(), all.end(), [&](const Message& one) { return one.id == message.id; })) return;
        put(known->second, std::move(message));
        if (uuid == open_) show_messages();
        tell_game_messages(uuid);
        return;
    }
    if (type != "message") return;
    Conversation& conversation = conversations_[uuid];
    const bool last = put(conversation, message);
    if (uuid == open_) last ? show_message(message) : show_messages();
    if (!game_) notify(uuid, message);
    uuid == game_open_ ? tell_game_messages(uuid) : tell_game_new(uuid, message);
    if ((uuid == open_ && looking()) || uuid == game_open_) {
        // The server only knows that a message is read when the conversation is asked.
        ask("GET", "/api/messages/" + net::escaped(uuid) + "?limit=1", "", [](const net::Reply&) {});
    } else {
        ++conversation.unread;
        show_people();
    }
}

void Chat::notify(const std::string& uuid, const Message& message) {
    for (const Friends::Friend& one : app_.friends().list()) {
        if (one.uuid != uuid) continue;
        std::string text = message.text.empty() && !message.files.empty() ? message.files.front().name : message.text;
        std::replace(text.begin(), text.end(), '\n', ' ');
        app_.notifications().show("chat:" + uuid, uuid, one.name, text);
    }
}

void Chat::look() {
    if (!looking()) return;
    Conversation& conversation = *opened();
    if (!conversation.loaded || conversation.unread > 0) load(open_, false);
    conversation.unread = 0;
    show_people();
}

// The last messages, or those before the first one that is shown.
void Chat::load(const std::string& uuid, bool older) {
    Conversation& conversation = conversations_[uuid];
    if (conversation.loading) return;
    conversation.loading = true;
    std::string path = "/api/messages/" + net::escaped(uuid) + "?limit=" + std::to_string(kPage);
    if (older && !conversation.messages.empty()) path += "&before=" + id_text(conversation.messages.front().sent);
    show_state();
    ask("GET", path, "", [this, uuid, older](const net::Reply& reply) {
        Conversation& conversation = conversations_[uuid];
        conversation.loading = false;
        if (!reply.ok()) {
            if (uuid == open_) {
                fail(error_of(reply));
                show_state();
            }
            tell_game_failure(uuid, "", error_of(reply));
            return;
        }
        Json json = parse_json(reply.body);
        std::vector<Message> messages;
        const cJSON* item;
        cJSON_ArrayForEach(item, cJSON_GetObjectItemCaseSensitive(json.get(), "messages")) messages.push_back(read(item, uuid));
        std::sort(messages.begin(), messages.end(), [](const Message& a, const Message& b) { return a.id < b.id; });
        const bool complete = messages.size() < kPage;
        if (!older) {
            // Between the first and the last one, the server is right: others were deleted.
            auto& known = conversation.messages;
            const double first = complete ? 0 : messages.front().id, last = messages.empty() ? 0 : messages.back().id;
            const bool gap = known.empty() || known.front().id > first || std::none_of(known.begin(), known.end(), [&](const Message& one) { return one.id >= first && one.id <= last; });
            known.erase(std::remove_if(known.begin(), known.end(), [&](const Message& one) { return one.id <= last && (gap || one.id >= first); }), known.end());
            if (gap) conversation.complete = false;
            conversation.loaded = true;
        }
        if (older || complete) conversation.complete = complete;
        for (Message& message : messages) put(conversation, std::move(message));
        if (uuid == open_) show_messages();
        tell_game_messages(uuid);
    });
}

void Chat::send() {
    if (open_.empty()) return;
    Conversation& conversation = *opened();
    const std::string text = trimmed(app_.ui.value("chat-input"));
    const auto& uploads = conversation.uploads;
    const bool uploading = std::any_of(uploads.begin(), uploads.end(), [](const Upload& one) { return one.id == 0; });
    if (conversation.sending || uploading || !app_.friends().reachable() || (text.empty() && uploads.empty())) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "to", open_.c_str());
    cJSON_AddStringToObject(json.get(), "content", text.c_str());
    cJSON* ids = cJSON_AddArrayToObject(json.get(), "attachment_ids");
    for (const Upload& one : uploads) cJSON_AddItemToArray(ids, cJSON_CreateNumber(one.id));
    conversation.sending = true;
    app_.ui.set("chat-input", "value", "");
    const std::vector<Upload> sent = std::move(conversation.uploads);
    conversation.uploads.clear();
    fail("");
    show_uploads();
    ask("POST", "/api/messages", print_json(json), [this, uuid = open_, text, sent](const net::Reply& reply) {
        Conversation& conversation = conversations_[uuid];
        conversation.sending = false;
        if (reply.ok()) {
            for (const Upload& one : sent) app_.ui.set_picture("upload-" + std::to_string(one.number), "");
            Json json = parse_json(reply.body);
            Message message = read(cJSON_GetObjectItemCaseSensitive(json.get(), "message"), uuid);
            const bool last = put(conversation, message);
            tell_game_messages(uuid);
            if (uuid != open_) return;
            last ? show_message(message) : show_messages();
            app_.ui.set("chat-messages", "scroll", "end");
            show_state();
            return;
        }
        // Nothing is lost, unless something else is already written.
        conversation.uploads.insert(conversation.uploads.begin(), sent.begin(), sent.end());
        if (uuid != open_) {
            if (conversation.draft.empty()) conversation.draft = text;
            return;
        }
        if (app_.ui.value("chat-input").empty()) app_.ui.set("chat-input", "value", text);
        fail(error_of(reply));
        show_uploads();
    });
    show_state();
}

void Chat::edit(const std::string& id) {
    stop_editing();
    const auto& all = opened()->messages;
    auto found = std::find_if(all.begin(), all.end(), [&](const Message& one) { return id_text(one.id) == id; });
    if (found == all.end()) return;
    editing_ = id;
    const std::string key = "message:" + id;
    app_.ui.set(key + "/field", "value", found->text);
    app_.ui.set_hidden(key + "/field", false);
    app_.ui.set_hidden(key + "/bubble", true);
    app_.ui.focus(key + "/field");
}

void Chat::stop_editing() {
    if (editing_.empty()) return;
    app_.ui.set_hidden("message:" + editing_ + "/field", true);
    app_.ui.set_hidden("message:" + editing_ + "/bubble", false);
    editing_.clear();
}

void Chat::save(const std::string& value) {
    const std::string text = trimmed(value), id = editing_;
    const auto& all = opened()->messages;
    auto found = std::find_if(all.begin(), all.end(), [&](const Message& one) { return id_text(one.id) == id; });
    if (text.empty() || found == all.end() || found->text == text) return stop_editing();
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "content", text.c_str());
    fail("");
    ask("PATCH", "/api/messages/" + id, print_json(json), [this, id, uuid = open_](const net::Reply& reply) {
        // The field stays open after a refusal.
        if (!reply.ok()) return uuid == open_ ? fail(error_of(reply)) : void();
        Json json = parse_json(reply.body);
        put(conversations_[uuid], read(cJSON_GetObjectItemCaseSensitive(json.get(), "message"), uuid));
        tell_game_messages(uuid);
        if (uuid != open_) return;
        if (editing_ == id) stop_editing();
        show_messages();
    });
}

void Chat::remove(double id) {
    ask("DELETE", "/api/messages/" + id_text(id), "", [this, id](const net::Reply& reply) {
        if (reply.ok() || reply.status == 404) forget(id);
        else fail(error_of(reply));
    });
}

void Chat::forget(double id) {
    for (auto& [uuid, conversation] : conversations_) {
        auto& all = conversation.messages;
        auto found = std::find_if(all.begin(), all.end(), [&](const Message& one) { return one.id == id; });
        if (found == all.end()) continue;
        all.erase(found);
        if (uuid == open_) show_messages();
        tell_game_messages(uuid);
        break;
    }
    // It was perhaps not read yet.
    const bool unread = std::any_of(conversations_.begin(), conversations_.end(), [](const auto& one) { return one.second.unread > 0; });
    if (unread) refresh();
}

// --- Files ---

void Chat::pick() {
    if (open_.empty() || opened()->uploads.size() >= kMaxUploads) return;
    fail("");
    desktop::Kinds kinds{{}, "\"public.image\", \"public.audio\", \"public.movie\""};
    for (const Type& type : kTypes)
        if (std::find(kinds.extensions.begin(), kinds.extensions.end(), type.extension) == kinds.extensions.end()) kinds.extensions.push_back(type.extension);
    desktop::pick_file(app_.ui.tr("chat.attach"), kinds, kMaxFile, [this, uuid = open_, session = session_](desktop::PickedFile file) {
        app_.ui.post([this, uuid, session, file = std::move(file)] {
            if (session != session_) return;
            if (file.no_picker) return fail("files.noPicker");
            if (file.too_big) return fail("chat.error.size");
            upload(uuid, file.name, file.content);
        });
    });
}

void Chat::attach(const std::string& name, const std::string& content) {
    fail("");
    if (!open_.empty()) upload(open_, name, content);
}

void Chat::upload(const std::string& uuid, const std::string& name, const std::string& content) {
    const std::string mime = mime_of(name);
    if (mime.empty()) return fail("chat.error.type");
    if (conversations_[uuid].uploads.size() >= kMaxUploads) return;
    Upload one;
    one.number = ++uploads_;
    one.name = name;
    one.kind = mime.substr(0, mime.find('/'));
    one.wanted = std::make_shared<std::atomic<bool>>(true);
    conversations_[uuid].uploads.push_back(one);
    if (uuid == open_) show_uploads();

    const std::string number = std::to_string(one.number);
    auto find = [this, uuid, number = one.number]() -> Upload* {
        for (Upload& one : conversations_[uuid].uploads)
            if (one.number == number) return &one;
        return nullptr;
    };
    auto progress = [this, uuid, find, session = session_, wanted = one.wanted, shown = 0.0](double ratio) mutable {
        if (ratio >= shown + 0.05) {
            shown = ratio;
            app_.ui.post([this, uuid, find, session, ratio] {
                Upload* one = session == session_ ? find() : nullptr;
                if (!one) return;
                one->progress = ratio;
                if (uuid == open_) app_.ui.set_progress("upload:" + std::to_string(one->number) + "/progress", ratio);
            });
        }
        return wanted->load();
    };
    ask([this, name, content, mime, number, progress, image = one.kind == "image"](const std::string& token) {
        if (image) app_.ui.set_picture("upload-" + number, content, kSmall);
        return net::upload(net::kApi + "/api/uploads", token, name, content, mime, progress);
    }, [this, uuid, find, number](const net::Reply& reply) {
        Json json = parse_json(reply.body);
        if (reply.ok()) show_quota(cJSON_GetObjectItemCaseSensitive(json.get(), "quota"));
        Upload* one = find();
        if (!one) return app_.ui.set_picture("upload-" + number, ""), void(); // removed by the player
        one->progress = 1;
        one->id = number_of(cJSON_GetObjectItemCaseSensitive(json.get(), "attachment"), "id");
        if (one->id == 0) {
            auto& uploads = conversations_[uuid].uploads;
            uploads.erase(uploads.begin() + (one - uploads.data()));
            app_.ui.set_picture("upload-" + number, "");
            if (uuid == open_) fail(reply.ok() ? "skins.error.generic" : error_of(reply));
        }
        if (uuid == open_) show_uploads();
    });
}

// Loads the pictures of the conversation one after the other, the newest first.
void Chat::next_picture() {
    if (loading_picture_ || open_.empty()) return;
    const auto& all = opened()->messages;
    for (auto message = all.rbegin(); message != all.rend(); ++message)
        for (const File& file : message->files) {
            if (file.kind != "image" || pictures_.count(file.id)) continue;
            loading_picture_ = true;
            auto shown = std::make_shared<bool>(false);
            ask([this, id = file.id, shown](const std::string& token) {
                net::Reply reply = net::download(file_url(id), token, kMaxFile);
                *shown = reply.ok() && app_.ui.set_picture("chat:" + id, reply.body, kThumbnail);
                reply.body.clear();
                return reply;
            }, [this, id = file.id, shown](const net::Reply& reply) {
                loading_picture_ = false;
                pictures_[id] = *shown;
                if (*shown && !open_.empty())
                    for (const Message& message : opened()->messages)
                        for (const File& file : message.files)
                            if (file.id == id) app_.ui.set_hidden("attachment:" + id + "/row", true);
                // Without the server, or after too many requests, the others wait for the next connection.
                if (reply.status != 0 && reply.status != 429) next_picture();
            });
            return;
        }
}

void Chat::view(const File& file) {
    viewing_ = file.id;
    // The small one until the other arrives.
    app_.ui.set("chat-view-image", "src", "chat:" + file.id);
    app_.ui.set_hidden("chat-view", false);
    ask([id = file.id](const std::string& token) { return net::download(file_url(id), token, kMaxFile); }, [this, id = file.id](const net::Reply& reply) {
        if (!reply.ok() || viewing_ != id) return;
        app_.work([this, id, body = reply.body] {
            if (!app_.ui.set_picture("chat-view", body, kFull)) return;
            app_.ui.post([this, id] {
                if (viewing_ == id) app_.ui.set("chat-view-image", "src", "chat-view");
                else if (viewing_.empty()) app_.ui.set_picture("chat-view", "");
            });
        });
    });
}

void Chat::open_file(const File& file) {
    // The extension comes from the type accepted by the server, never from the sender: this file is not a program.
    const std::string extension = extension_of(file.mime);
    if (extension.empty()) return fail("chat.error.type");
    fail("");
    const std::string key = "attachment:" + file.id;
    app_.ui.set_disabled(key, true);
    ask([id = file.id, extension](const std::string& token) {
        net::Reply reply = net::download(file_url(id), token, kMaxFile);
        if (!reply.ok()) return reply;
        std::string name = id.substr(0, id.find('.'));
        name.erase(std::remove_if(name.begin(), name.end(), [](char c) { return !isalnum(static_cast<unsigned char>(c)) && c != '_'; }), name.end());
        const std::filesystem::path folder = storage::path("opened");
        std::error_code ignored;
        std::filesystem::create_directories(folder, ignored);
        const std::string path = (folder / (name + "." + extension)).string();
        reply.status = storage::write(path, reply.body) ? 200 : 500;
        reply.body = path;
        return reply;
    }, [this, key, id = file.id](const net::Reply& reply) {
        for (const Message& message : opened()->messages)
            for (const File& file : message.files)
                if (file.id == id) app_.ui.set_disabled(key, false);
        if (reply.ok()) desktop::open_file(reply.body);
        else fail(error_of(reply));
    });
}

// --- Screen ---

void Chat::fail(const std::string& error) {
    app_.ui.set_hidden("chat-error", error.empty());
    if (!error.empty()) app_.ui.set_tr("chat-error", error);
}

void Chat::open(const std::string& uuid) {
    if (uuid != open_) {
        stop_editing();
        if (!open_.empty()) opened()->draft = app_.ui.value("chat-input");
        open_ = uuid;
        if (pictures_.size() > kMaxPictures) {
            for (const auto& [id, shown] : pictures_)
                if (shown) app_.ui.set_picture("chat:" + id, "");
            pictures_.clear();
        }
        fail("");
        app_.ui.set("chat-input", "value", opened()->draft);
        show_messages();
        show_uploads();
        app_.ui.set("chat-messages", "scroll", "end");
    }
    show_people();
    app_.ui.focus("chat-input");
    look();
}

void Chat::cancel() {
    stop_editing();
    viewing_.clear();
    app_.ui.set_hidden("chat-view", true);
    app_.ui.set_picture("chat-view", "");
}

void Chat::refresh_text() {
    show_people();
    if (!open_.empty()) show_messages();
}

void Chat::show_people() {
    husk::Window& ui = app_.ui;
    const Friends& friends = app_.friends();
    const auto& all = friends.list();
    if (!open_.empty() && friends.loaded() && friends.reachable() &&
        std::none_of(all.begin(), all.end(), [this](const Friends::Friend& one) { return one.uuid == open_; })) {
        // Not a friend anymore.
        conversations_.erase(open_);
        open_.clear();
        editing_.clear();
    }
    ui.set_text("chat-online", ui.value("online"));
    ui.set_hidden("chat-hint", friends.reachable() && !all.empty());
    ui.set_tr("chat-hint", !friends.reachable() ? "maintenance.desc" : friends.loaded() ? "friends.empty" : "friends.loading");
    ui.clear("chat-people");
    for (const Friends::Friend& one : all) {
        const std::string key = "chat-with:" + one.uuid;
        if (!ui.add("chat-people", "chat-person", key)) continue;
        const int unread = conversations_.count(one.uuid) ? conversations_[one.uuid].unread : 0;
        ui.set_active(key, one.uuid == open_);
        ui.set_text(key + "/name", one.name);
        ui.set(key + "/name", "opacity", one.status == "offline" ? "0.5" : "1");
        ui.set_tr(key + "/status", "friends." + one.status);
        ui.set(key + "/dot", "background", one.status);
        ui.set(key + "/state", "tip", "friends." + one.status);
        ui.set_hidden(key + "/unread", unread == 0);
        ui.set_text(key + "/count", unread > 9 ? "9+" : std::to_string(unread));
        app_.friends().show_head(key, one.uuid);
    }
    show_header();
    show_unread();
    tell_game_people();
}

int Chat::unread() const {
    int total = 0;
    for (const auto& [uuid, conversation] : conversations_) total += conversation.unread;
    return total;
}

void Chat::show_unread() {
    const int total = unread();
    app_.refresh_tray();
    app_.ui.set_hidden("unread", total == 0);
    app_.ui.set_text("unread-count", total > 9 ? "9+" : std::to_string(total));
}

void Chat::show_header() {
    husk::Window& ui = app_.ui;
    ui.set_hidden("chat-active", open_.empty());
    ui.set_hidden("chat-choose", !open_.empty());
    if (open_.empty()) return;
    for (const Friends::Friend& one : app_.friends().list()) {
        if (one.uuid != open_) continue;
        ui.set_text("chat-name", one.name);
        ui.set_tr("chat-status", "friends." + one.status);
        ui.set("chat-dot", "background", one.status);
        ui.set("chat-state", "tip", "friends." + one.status);
        ui.set("chat-head", "src", "head-" + one.uuid);
    }
    show_state();
}

// What can be done now.
void Chat::show_state() {
    if (open_.empty()) return;
    husk::Window& ui = app_.ui;
    const Conversation& conversation = *opened();
    const bool reachable = app_.friends().reachable();
    const auto& uploads = conversation.uploads;
    const bool uploading = std::any_of(uploads.begin(), uploads.end(), [](const Upload& one) { return one.id == 0; });
    ui.set_disabled("chat-send", !reachable || uploading || conversation.sending);
    ui.set_disabled("chat-attach", !reachable || uploads.size() >= kMaxUploads);
    ui.set_hidden("chat-loading", !conversation.loading);
    ui.set_hidden("chat-nothing", !conversation.messages.empty() || !conversation.loaded);
}

void Chat::show_messages() {
    husk::Window& ui = app_.ui;
    const std::string editing = editing_;
    const std::string text = editing.empty() ? "" : ui.value("message:" + editing + "/field");
    editing_.clear();
    last_day_.clear();
    ui.clear("chat-messages");
    for (const Message& message : opened()->messages) show_message(message);
    if (!editing.empty()) edit(editing);
    if (!editing_.empty()) ui.set("message:" + editing + "/field", "value", text);
    show_state();
}

void Chat::show_message(const Message& message) {
    husk::Window& ui = app_.ui;
    const std::tm time = local_time(static_cast<std::time_t>(message.sent / 1000));
    const std::string day = written(time, "%Y%m%d");
    if (day != last_day_) {
        last_day_ = day;
        ui.add("chat-messages", "chat-day", "day:" + day);
        if (day == written(local_time(std::time(nullptr)), "%Y%m%d")) {
            ui.set_tr("day:" + day, "chat.today");
        } else {
            ui.set_text("day:" + day, written_date(ui, time));
        }
    }
    const std::string key = "message:" + id_text(message.id);
    if (!ui.add("chat-messages", message.mine ? "chat-mine" : "chat-theirs", key)) return;
    if (!message.mine) {
        for (const Friends::Friend& one : app_.friends().list())
            if (one.uuid == open_) ui.set_text(key + "/author", one.name);
        ui.set(key + "/head", "src", "head-" + open_);
    }
    ui.set_text(key + "/text", message.text);
    ui.set_hidden(key + "/bubble", message.text.empty());
    ui.set_hidden(key + "/copy", message.text.empty());
    if (message.mine) ui.set_hidden(key + "/edit", message.text.empty());
    ui.set_text(key + "/time", written(time, "%H:%M") + (message.edited ? " · " + ui.tr("chat.edited") : ""));
    for (const File& file : message.files) {
        const std::string row = "attachment:" + file.id;
        if (!ui.add((key + "/files").c_str(), "chat-file", row)) continue;
        ui.set_text(row + "/name", file.name);
        char size[32];
        const double mega = file.size / (1024 * 1024);
        snprintf(size, sizeof(size), mega < 10 ? "%.1f" : "%.0f", std::max(mega, 0.1));
        ui.set_text(row + "/size", filled(ui.tr("chat.size"), "{size}", size));
        ui.set(row + "/icon", "name", file.kind == "image" || file.kind == "audio" || file.kind == "video" ? file.kind : "file");
        auto picture = pictures_.find(file.id);
        ui.set_hidden(row + "/row", picture != pictures_.end() && picture->second);
        ui.set(row + "/picture", "src", "chat:" + file.id);
    }
    ui.set_hidden(key + "/files", message.files.empty());
    ui.set_hidden("chat-nothing", true);
    if (!message.files.empty()) next_picture();
}

void Chat::show_uploads() {
    husk::Window& ui = app_.ui;
    ui.clear("chat-uploads");
    if (open_.empty()) return;
    const auto& uploads = opened()->uploads;
    ui.set_hidden("chat-uploads", uploads.empty());
    for (const Upload& one : uploads) {
        const std::string key = "upload:" + std::to_string(one.number);
        if (!ui.add("chat-uploads", "chat-upload", key)) continue;
        const bool image = one.kind == "image";
        ui.set(key + "/picture", "src", "upload-" + std::to_string(one.number));
        ui.set_hidden(key + "/other", image);
        if (!image) ui.set(key + "/icon", "name", one.kind);
        ui.set_text(key + "/name", one.name);
        ui.set_progress(key + "/progress", one.progress);
        ui.set_hidden(key + "/progress", one.id != 0);
    }
    show_state();
}

void Chat::show_quota(const cJSON* quota) {
    const double used = number_of(quota, "used"), limit = number_of(quota, "limit");
    app_.ui.set_hidden("chat-quota-line", used <= 0 || limit <= 0);
    if (used <= 0 || limit <= 0) return;
    app_.ui.set_progress("chat-quota", used / limit);
    std::string text = filled(app_.ui.tr("chat.quota"), "{used}", std::to_string(std::lround(std::ceil(used / (1024 * 1024)))));
    app_.ui.set_text("chat-quota-text", filled(text, "{limit}", std::to_string(std::lround(limit / (1024 * 1024)))));
}

// --- Menu in the game ---

void Chat::from_game(const std::string& request) {
    if (request.empty()) {
        game_ = false;
        game_open_.clear();
        app_.friends().set_client(false);
        return;
    }
    Json json = parse_json(request);
    const std::string type = text_of(json.get(), "type");
    if (type == "hello") {
        game_ = true;
        game_heads_.clear();
        app_.friends().set_client(true);
        tell_game_people();
    } else if (type == "open") {
        const std::string uuid = text_of(json.get(), "uuid");
        const auto& all = app_.friends().list();
        if (std::none_of(all.begin(), all.end(), [&](const Friends::Friend& one) { return one.uuid == uuid; })) return;
        game_open_ = uuid;
        Conversation& conversation = conversations_[uuid];
        if (!conversation.loaded || conversation.unread > 0) load(uuid, false);
        conversation.unread = 0;
        show_people();
        tell_game_messages(uuid);
    } else if (type == "close") {
        game_open_.clear();
    } else if (type == "players") {
        ask_players(cJSON_GetObjectItemCaseSensitive(json.get(), "players"));
    } else if (type == "file") {
        tell_game_picture(text_of(json.get(), "id"), static_cast<int>(number_of(json.get(), "size")));
    } else if (type == "older") {
        if (!game_open_.empty() && !conversations_[game_open_].complete) load(game_open_, true);
    } else if (type == "send" && !game_open_.empty()) {
        send_from_game(game_open_, trimmed(text_of(json.get(), "text")));
    }
}

// Those of the server where the player is: which ones use CeroClient too. Without an answer, the game asks again later.
void Chat::ask_players(const cJSON* ids) {
    if (!cJSON_IsArray(ids) || !app_.friends().reachable()) return;
    Json json(cJSON_CreateObject());
    cJSON_AddItemToObject(json.get(), "players", cJSON_Duplicate(ids, true));
    ask("POST", "/api/players", print_json(json), [this, asked = print_json(json)](const net::Reply& reply) {
        const Json question = parse_json(asked), answer = parse_json(reply.body);
        const cJSON* using_it = cJSON_GetObjectItemCaseSensitive(answer.get(), "players");
        if (!reply.ok() || !game_ || !using_it) return;
        Json out(cJSON_CreateObject());
        cJSON_AddStringToObject(out.get(), "type", "players");
        cJSON_AddItemToObject(out.get(), "asked", cJSON_Duplicate(cJSON_GetObjectItemCaseSensitive(question.get(), "players"), true));
        cJSON_AddItemToObject(out.get(), "players", cJSON_Duplicate(using_it, true));
        if (const cJSON* capes = cJSON_GetObjectItemCaseSensitive(answer.get(), "capes"))
            cJSON_AddItemToObject(out.get(), "capes", cJSON_Duplicate(capes, true));
        bridge_send_to_game(print_json(out).c_str());
    });
}

// What is being written in the launcher stays there.
void Chat::send_from_game(const std::string& uuid, const std::string& text) {
    if (text.empty()) return;
    if (!app_.friends().reachable()) return tell_game_failure(uuid, text, "skins.error.offline");
    if (conversations_[uuid].sending) return tell_game_failure(uuid, text, "chat.error.fast");
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "to", uuid.c_str());
    cJSON_AddStringToObject(json.get(), "content", text.c_str());
    conversations_[uuid].sending = true;
    if (uuid == open_) show_state();
    ask("POST", "/api/messages", print_json(json), [this, uuid, text](const net::Reply& reply) {
        Conversation& conversation = conversations_[uuid];
        conversation.sending = false;
        if (reply.ok()) {
            Json json = parse_json(reply.body);
            put(conversation, read(cJSON_GetObjectItemCaseSensitive(json.get(), "message"), uuid));
            if (uuid == open_) show_messages();
            tell_game_messages(uuid);
        } else {
            tell_game_failure(uuid, text, error_of(reply));
        }
        if (uuid == open_) show_state();
    });
}

void Chat::tell_game_people() {
    if (!game_) return;
    const Friends& friends = app_.friends();
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "friends");
    cJSON_AddBoolToObject(json.get(), "reachable", friends.reachable());
    cJSON_AddBoolToObject(json.get(), "loaded", friends.loaded());
    cJSON* list = cJSON_AddArrayToObject(json.get(), "friends");
    bool open = false;
    for (const Friends::Friend& one : friends.list()) {
        cJSON* item = cJSON_CreateObject();
        cJSON_AddStringToObject(item, "uuid", one.uuid.c_str());
        cJSON_AddStringToObject(item, "name", one.name.c_str());
        cJSON_AddStringToObject(item, "status", one.status.c_str());
        auto known = conversations_.find(one.uuid);
        cJSON_AddNumberToObject(item, "unread", known == conversations_.end() ? 0 : known->second.unread);
        cJSON_AddItemToArray(list, item);
        open |= one.uuid == game_open_;
    }
    if (!open) game_open_.clear();
    bridge_send_to_game(print_json(json).c_str());
    for (const Friends::Friend& one : friends.list()) tell_game_head(one.uuid);
}

void Chat::tell_game_head(const std::string& uuid) {
    const std::string png = app_.friends().head(uuid);
    if (!game_ || png.empty() || !game_heads_.insert(uuid).second) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "head");
    cJSON_AddStringToObject(json.get(), "uuid", uuid.c_str());
    cJSON_AddStringToObject(json.get(), "data", net::base64(png).c_str());
    bridge_send_to_game(print_json(json).c_str());
}

// A picture of the conversation, small enough for the game and in a format that it reads. Always answers.
void Chat::tell_game_picture(const std::string& id, int size) {
    const auto tell = [this, id, size](const std::string& png) {
        if (!game_) return;
        Json json(cJSON_CreateObject());
        cJSON_AddStringToObject(json.get(), "type", "file");
        cJSON_AddStringToObject(json.get(), "id", id.c_str());
        cJSON_AddNumberToObject(json.get(), "size", size);
        if (!png.empty()) cJSON_AddStringToObject(json.get(), "data", net::base64(png).c_str());
        bridge_send_to_game(print_json(json).c_str());
    };
    bool known = false;
    if (!game_open_.empty())
        for (const Message& message : conversations_[game_open_].messages)
            for (const File& file : message.files) known |= file.id == id && file.kind == "image";
    if (!known) return tell("");
    ask([this, id, side = std::clamp(size, 64, kGamePicture)](const std::string& token) {
        net::Reply reply = net::download(file_url(id), token, kMaxFile);
        reply.body = reply.ok() ? app_.ui.shrunk(reply.body, side) : "";
        return reply;
    }, [tell](const net::Reply& reply) { tell(reply.body); });
}

void Chat::tell_game_messages(const std::string& uuid) {
    if (!game_ || uuid != game_open_) return;
    const Conversation& conversation = conversations_[uuid];
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "conversation");
    cJSON_AddStringToObject(json.get(), "uuid", uuid.c_str());
    cJSON_AddBoolToObject(json.get(), "loaded", conversation.loaded);
    cJSON_AddBoolToObject(json.get(), "complete", conversation.complete);
    cJSON_AddBoolToObject(json.get(), "sending", conversation.sending);
    cJSON* list = cJSON_AddArrayToObject(json.get(), "messages");
    for (const Message& message : conversation.messages) {
        cJSON* item = cJSON_CreateObject();
        cJSON_AddNumberToObject(item, "id", message.id);
        cJSON_AddNumberToObject(item, "sent", message.sent);
        cJSON_AddBoolToObject(item, "mine", message.mine);
        cJSON_AddBoolToObject(item, "edited", message.edited);
        cJSON_AddStringToObject(item, "text", message.text.c_str());
        cJSON* files = cJSON_AddArrayToObject(item, "files");
        cJSON* pictures = cJSON_AddArrayToObject(item, "pictures"); // one for each file, empty for the others
        for (const File& file : message.files) {
            cJSON_AddItemToArray(files, cJSON_CreateString(file.name.c_str()));
            cJSON_AddItemToArray(pictures, cJSON_CreateString(file.kind == "image" ? file.id.c_str() : ""));
        }
        cJSON_AddItemToArray(list, item);
    }
    bridge_send_to_game(print_json(json).c_str());
}

void Chat::tell_game_new(const std::string& uuid, const Message& message) {
    if (!game_) return;
    for (const Friends::Friend& one : app_.friends().list()) {
        if (one.uuid != uuid) continue;
        Json json(cJSON_CreateObject());
        cJSON_AddStringToObject(json.get(), "type", "message");
        cJSON_AddStringToObject(json.get(), "uuid", uuid.c_str());
        cJSON_AddStringToObject(json.get(), "name", one.name.c_str());
        cJSON_AddStringToObject(json.get(), "text", (message.text.empty() && !message.files.empty() ? message.files.front().name : message.text).c_str());
        bridge_send_to_game(print_json(json).c_str());
    }
}

void Chat::tell_game_failure(const std::string& uuid, const std::string& text, const std::string& error) {
    if (!game_ || uuid != game_open_) return;
    Json json(cJSON_CreateObject());
    cJSON_AddStringToObject(json.get(), "type", "failed");
    cJSON_AddStringToObject(json.get(), "uuid", uuid.c_str());
    cJSON_AddStringToObject(json.get(), "text", text.c_str());
    cJSON_AddStringToObject(json.get(), "error", app_.ui.tr(error).c_str());
    bridge_send_to_game(print_json(json).c_str());
}
