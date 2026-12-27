extern "C" {
#include "../../include/platform/platform_defines.h"
#include "../../include/platform/keyring.h"
}

#if defined(__linux__) || defined(__BSD__)

#include <chrono>
#include <condition_variable>
#include <cstring>
#include <mutex>
#include <thread>

#include <dlfcn.h>
#include <gio/gio.h>

namespace {

// The part of libsecret used here. It is opened if it exists, so that the launcher starts without it.
struct Schema {
    const char* name;
    int flags;
    struct {
        const char* name;
        int type;
    } attributes[32];
    int reserved;
    void* reserved_pointers[7];
};

const Schema kSchema = {"fr.cerostudio.ceroclient", 0, {{"account", 0}}, 0, {}};
constexpr const char* kDefault = "default"; // SECRET_COLLECTION_DEFAULT
constexpr int kQuick = 5;
constexpr int kUnlock = 90; // time to write a password

struct Library {
    void* (*service)(int, GCancellable*, GError**) = nullptr;
    void* (*collection)(void*, const char*, int, GCancellable*, GError**) = nullptr;
    gboolean (*locked)(void*) = nullptr;
    gboolean (*store)(const Schema*, GHashTable*, const char*, const char*, const char*, GCancellable*, GError**) = nullptr;
    char* (*lookup)(const Schema*, GHashTable*, GCancellable*, GError**) = nullptr;
    gboolean (*clear)(const Schema*, GHashTable*, GCancellable*, GError**) = nullptr;
    void (*release)(char*) = nullptr;
    bool ready = false;

    Library() {
        void* handle = dlopen("libsecret-1.so.0", RTLD_NOW | RTLD_LOCAL);
        ready = handle && find(handle, "secret_service_get_sync", service) && find(handle, "secret_collection_for_alias_sync", collection)
                && find(handle, "secret_collection_get_locked", locked) && find(handle, "secret_password_storev_sync", store)
                && find(handle, "secret_password_lookupv_sync", lookup) && find(handle, "secret_password_clearv_sync", clear)
                && find(handle, "secret_password_free", release);
    }

    template <typename Function>
    static bool find(void* handle, const char* name, Function& function) {
        function = reinterpret_cast<Function>(dlsym(handle, name));
        return function != nullptr;
    }
};

const Library& library() {
    static const Library loaded;
    return loaded;
}

// Gives up after some seconds: a keyring that does not answer must not stop the launcher.
class Limit {
public:
    explicit Limit(int seconds) : cancel_(g_cancellable_new()), thread_([this, seconds] {
        std::unique_lock<std::mutex> lock(mutex_);
        if (!done_.wait_for(lock, std::chrono::seconds(seconds), [this] { return finished_; })) g_cancellable_cancel(cancel_);
    }) {}

    ~Limit() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            finished_ = true;
        }
        done_.notify_one();
        thread_.join();
        g_object_unref(cancel_);
    }

    GCancellable* get() const { return cancel_; }

private:
    GCancellable* cancel_;
    std::mutex mutex_;
    std::condition_variable done_;
    bool finished_ = false;
    std::thread thread_;
};

struct Attributes {
    GHashTable* table = g_hash_table_new(g_str_hash, g_str_equal);
    Attributes() { g_hash_table_insert(table, const_cast<char*>("account"), const_cast<char*>("minecraft")); }
    ~Attributes() { g_hash_table_unref(table); }
};

enum class State { Missing, Locked, Open };

// Only a keyring that the player already has: we never ask to create one.
State state() {
    if (!library().ready) return State::Missing;
    const Limit limit(kQuick);
    void* service = library().service(0, limit.get(), nullptr);
    if (!service) return State::Missing;
    State state = State::Missing;
    if (void* collection = library().collection(service, kDefault, 0, limit.get(), nullptr)) {
        state = library().locked(collection) ? State::Locked : State::Open;
        g_object_unref(collection);
    }
    g_object_unref(service);
    return state;
}

} // namespace

extern "C" int keyring_store(const char* secret) {
    if (state() != State::Open) return 0;
    const Attributes attributes;
    const Limit limit(kQuick);
    return library().store(&kSchema, attributes.table, kDefault, "CeroClient", secret, limit.get(), nullptr) ? 1 : 0;
}

extern "C" char* keyring_load(void) {
    const State now = state();
    if (now == State::Missing) return nullptr;
    const Attributes attributes;
    const Limit limit(now == State::Locked ? kUnlock : kQuick);
    char* found = library().lookup(&kSchema, attributes.table, limit.get(), nullptr);
    if (!found) return nullptr;
    char* secret = strdup(found);
    library().release(found);
    return secret;
}

extern "C" void keyring_clear(void) {
    if (state() == State::Missing) return;
    const Attributes attributes;
    const Limit limit(kQuick);
    library().clear(&kSchema, attributes.table, limit.get(), nullptr);
}

#else

extern "C" int keyring_store(const char*) { return 0; }
extern "C" char* keyring_load(void) { return nullptr; }
extern "C" void keyring_clear(void) {}

#endif
