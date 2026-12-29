// Husk UI for C++. The library is loaded while the application runs.
#ifndef HUSK_HPP
#define HUSK_HPP

#include "husk.h"

#include <functional>
#include <memory>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

#ifdef _WIN32
#include <windows.h>
#else
#include <dlfcn.h>
#endif

#define HUSK_FUNCTIONS(use) \
    use(husk_abi) use(husk_create) use(husk_popup) use(husk_run) use(husk_quit) use(husk_show) use(husk_hide) \
    use(husk_minimize) use(husk_post) use(husk_load_theme) use(husk_set_color) use(husk_load) \
    use(husk_add) use(husk_remove) use(husk_clear) use(husk_set) use(husk_value) \
    use(husk_set_picture) use(husk_set_model) use(husk_copy) use(husk_add_language) use(husk_set_language) use(husk_language) \
    use(husk_languages) use(husk_shrink) use(husk_translate) use(husk_click) use(husk_snapshot)

namespace husk {

class Library {
public:
    // The path must be complete, so that no other folder can provide the library.
    bool open(const std::string& path, std::string& error) {
#ifdef _WIN32
        HMODULE module = LoadLibraryExA(path.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        if (!module) {
            error = path + ": " + std::to_string(GetLastError());
            return false;
        }
        auto find = [&](const char* name) { return reinterpret_cast<void*>(GetProcAddress(module, name)); };
#else
        void* module = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!module) {
            const char* reason = dlerror();
            error = reason ? reason : path;
            return false;
        }
        auto find = [&](const char* name) { return dlsym(module, name); };
#endif
#define HUSK_FIND(name) \
        name = reinterpret_cast<decltype(&::name)>(find(#name)); \
        if (!name) { error = std::string(#name) + " missing"; return false; }
        HUSK_FUNCTIONS(HUSK_FIND)
#undef HUSK_FIND
        if (husk_abi() != HUSK_ABI) {
            error = "version " + std::to_string(husk_abi()) + " instead of " + std::to_string(HUSK_ABI);
            return false;
        }
        return true;
    }

#define HUSK_DECLARE(name) decltype(&::name) name = nullptr;
    HUSK_FUNCTIONS(HUSK_DECLARE)
#undef HUSK_DECLARE
};

class Window {
public:
    using Reader = std::function<bool(const char* path, std::string& content)>;
    using Handler = std::function<void(const std::string& value)>;
    // For the elements of a list: the key of the row, then the id inside it.
    using RowHandler = std::function<void(const std::string& key, const std::string& part)>;

    Reader read;
    std::function<void(const char*)> log;

    bool open(const std::string& library, const char* title, int width, int height, std::string& error) {
        if (!lib_.open(library, error)) return false;
        HuskHost host = {this, on_read, on_event, on_log};
        husk_ = lib_.husk_create(&host, title, width, height);
        if (!husk_) error = "no window";
        return husk_ != nullptr;
    }

    // Above all the applications, in the corner of the screen. It is as high as its content.
    bool open_popup(const Window& main, int width) {
        lib_ = main.lib_;
        HuskHost host = {this, on_read, on_event, on_log};
        husk_ = lib_.husk_popup(main.husk_, &host, width);
        return husk_ != nullptr;
    }

    bool is_open() const { return husk_ != nullptr; }

    bool run() { return lib_.husk_run(husk_); }
    void quit() { lib_.husk_quit(husk_); }
    void show() { lib_.husk_show(husk_); }
    void hide() { lib_.husk_hide(husk_); }
    void minimize() { lib_.husk_minimize(husk_); }

    // Runs the function on the main thread.
    void post(std::function<void()> work) {
        lib_.husk_post(husk_, [](void* user) {
            std::unique_ptr<std::function<void()>> work(static_cast<std::function<void()>*>(user));
            (*work)();
        }, new std::function<void()>(std::move(work)));
    }

    bool load_theme(const char* path) { return lib_.husk_load_theme(husk_, path); }
    bool load(const char* path) { return lib_.husk_load(husk_, path); }
    void set_color(const char* name, const std::string& value) { lib_.husk_set_color(husk_, name, value.c_str()); }

    bool add(const char* parent, const char* model, const std::string& key) {
        return lib_.husk_add(husk_, parent, model, key.c_str());
    }
    void remove(const std::string& id) { lib_.husk_remove(husk_, id.c_str()); }
    void clear(const std::string& id) { lib_.husk_clear(husk_, id.c_str()); }

    void set(const std::string& id, const char* name, const std::string& value) {
        lib_.husk_set(husk_, id.c_str(), name, value.c_str());
    }
    void set_text(const std::string& id, const std::string& text) { set(id, "text", text); }
    // Follows the language.
    void set_tr(const std::string& id, const std::string& key) { set(id, "tr", key); }
    void set_hidden(const std::string& id, bool hidden) { set(id, "hidden", hidden ? "true" : "false"); }
    void set_active(const std::string& id, bool active) { set(id, "active", active ? "true" : "false"); }
    void set_disabled(const std::string& id, bool disabled) { set(id, "disabled", disabled ? "true" : "false"); }
    void set_progress(const std::string& id, double ratio) { set(id, "value", std::to_string(ratio)); }
    void focus(const std::string& id) { set(id, "focus", "true"); }

    std::string value(const std::string& id) const {
        std::string text;
        lib_.husk_value(husk_, id.c_str(), append, &text);
        return text;
    }

    bool set_picture(const std::string& name, std::string_view data, unsigned max_side = 0) {
        return lib_.husk_set_picture(husk_, name.c_str(), reinterpret_cast<const uint8_t*>(data.data()), data.size(), max_side);
    }
    bool set_model(const std::string& name, std::string_view data) {
        return lib_.husk_set_model(husk_, name.c_str(), reinterpret_cast<const uint8_t*>(data.data()), data.size());
    }
    void copy(const std::string& text) { lib_.husk_copy(husk_, text.c_str()); }

    void add_language(const std::string& code, const std::string& path) {
        lib_.husk_add_language(husk_, code.c_str(), path.c_str());
    }
    void set_language(const std::string& code) { lib_.husk_set_language(husk_, code.c_str()); }
    std::string language() const {
        std::string code;
        lib_.husk_language(husk_, append, &code);
        return code;
    }
    // Code and name.
    std::vector<std::pair<std::string, std::string>> languages() const {
        std::vector<std::pair<std::string, std::string>> all;
        lib_.husk_languages(husk_, [](void* target, const uint8_t* data, size_t size) {
            std::string line(reinterpret_cast<const char*>(data), size);
            size_t cut = line.find('\n');
            static_cast<decltype(all)*>(target)->emplace_back(line.substr(0, cut), line.substr(cut + 1));
        }, &all);
        return all;
    }
    std::string tr(const std::string& key) const {
        std::string text;
        lib_.husk_translate(husk_, key.c_str(), append, &text);
        return text;
    }

    // Another copy of a picture, in PNG, at most this wide and high. Empty if it cannot be read. From any thread.
    std::string shrunk(const std::string& data, int max_side) const {
        std::string png;
        lib_.husk_shrink(reinterpret_cast<const uint8_t*>(data.data()), data.size(), max_side, append, &png);
        return png;
    }

    bool click(const std::string& id) { return lib_.husk_click(husk_, id.c_str()); }
    bool snapshot(const char* path, int width, int height, float scale) {
        return lib_.husk_snapshot(husk_, path, width, height, scale);
    }

    void on(const char* kind, const std::string& id, Handler handler) {
        handlers_.push_back({kind, id, std::move(handler), nullptr});
    }
    void on_click(const std::string& id, std::function<void()> handler) {
        on("click", id, [handler = std::move(handler)](const std::string&) { handler(); });
    }
    // Rows whose key starts with "list:".
    void on_row(const char* kind, const std::string& list, RowHandler handler) {
        handlers_.push_back({kind, list + ":", nullptr, std::move(handler)});
    }

private:
    struct Entry {
        std::string kind, id;
        Handler handler;
        RowHandler row;
    };

    static void append(void* target, const uint8_t* data, size_t size) {
        static_cast<std::string*>(target)->append(reinterpret_cast<const char*>(data), size);
    }

    static int on_read(void* user, const char* path, HuskGive give, void* target) {
        auto* self = static_cast<Window*>(user);
        std::string content;
        if (!self->read || !self->read(path, content)) return 0;
        give(target, reinterpret_cast<const uint8_t*>(content.data()), content.size());
        return 1;
    }

    static void on_log(void* user, const char* message) {
        auto* self = static_cast<Window*>(user);
        if (self->log) self->log(message);
    }

    static void on_event(void* user, const char* kind, const char* id, const char* value) {
        auto* self = static_cast<Window*>(user);
        const std::string name = id;
        for (const Entry& entry : self->handlers_) {
            if (entry.kind != kind) continue;
            if (entry.handler && entry.id == name) return entry.handler(value);
            if (entry.row && name.rfind(entry.id, 0) == 0) {
                const std::string key = name.substr(entry.id.size());
                const size_t cut = key.find('/');
                return entry.row(key.substr(0, cut), cut == std::string::npos ? "" : key.substr(cut + 1));
            }
        }
    }

    Library lib_;
    Husk* husk_ = nullptr;
    std::vector<Entry> handlers_;
};

} // namespace husk

#endif
