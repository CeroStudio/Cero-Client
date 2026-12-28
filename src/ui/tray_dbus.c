// Icon near the clock on Linux and FreeBSD: StatusNotifierItem for the icon, com.canonical.dbusmenu for its menu.
// KDE and most desktops have it, GNOME with the AppIndicator extension.
#include "../../include/platform/platform_defines.h"

#if defined(__linux__) || defined(__BSD__)

#include "../../include/core/logger.h"
#include "../../include/ui/tray.h"

#include <gio/gio.h>
#include <string.h>
#include <unistd.h>

#define WATCHER "org.kde.StatusNotifierWatcher"
#define ITEM_PATH "/StatusNotifierItem"
#define MENU_PATH "/StatusNotifierItem/Menu"
#define MENU "com.canonical.dbusmenu"

static const char INTERFACES[] =
    "<node>"
    "<interface name='org.kde.StatusNotifierItem'>"
    "<property name='Category' type='s' access='read'/><property name='Id' type='s' access='read'/>"
    "<property name='Title' type='s' access='read'/><property name='Status' type='s' access='read'/>"
    "<property name='WindowId' type='i' access='read'/><property name='IconName' type='s' access='read'/>"
    "<property name='ItemIsMenu' type='b' access='read'/><property name='Menu' type='o' access='read'/>"
    "<method name='Activate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
    "<method name='SecondaryActivate'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
    "<method name='ContextMenu'><arg type='i' direction='in'/><arg type='i' direction='in'/></method>"
    "<method name='Scroll'><arg type='i' direction='in'/><arg type='s' direction='in'/></method>"
    "</interface>"
    "<interface name='" MENU "'>"
    "<property name='Version' type='u' access='read'/><property name='TextDirection' type='s' access='read'/>"
    "<property name='Status' type='s' access='read'/><property name='IconThemePath' type='as' access='read'/>"
    "<method name='GetLayout'><arg type='i' direction='in'/><arg type='i' direction='in'/><arg type='as' direction='in'/>"
    "<arg type='u' direction='out'/><arg type='(ia{sv}av)' direction='out'/></method>"
    "<method name='GetGroupProperties'><arg type='ai' direction='in'/><arg type='as' direction='in'/>"
    "<arg type='a(ia{sv})' direction='out'/></method>"
    "<method name='GetProperty'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='out'/></method>"
    "<method name='Event'><arg type='i' direction='in'/><arg type='s' direction='in'/><arg type='v' direction='in'/>"
    "<arg type='u' direction='in'/></method>"
    "<method name='EventGroup'><arg type='a(isvu)' direction='in'/><arg type='ai' direction='out'/></method>"
    "<method name='AboutToShow'><arg type='i' direction='in'/><arg type='b' direction='out'/></method>"
    "<method name='AboutToShowGroup'><arg type='ai' direction='in'/><arg type='ai' direction='out'/><arg type='ai' direction='out'/></method>"
    "<signal name='LayoutUpdated'><arg type='u'/><arg type='i'/></signal>"
    "</interface>"
    "</node>";

typedef struct {
    gint32 number, parent; // the root, which has no line, is 0
    char* id;
    char* label;
} Line;

// Everything here belongs to the thread of the icon, except the first four.
static GThread* g_thread = NULL;
static GMainContext* g_context = NULL;
static GMainLoop* g_loop = NULL;
static gint g_shown = 0;
static tray_show_cb g_on_show = NULL;
static tray_action_cb g_on_action = NULL;
static GDBusConnection* g_bus = NULL;
static char* g_name = NULL;
static char* g_icon = NULL;
static GPtrArray* g_lines = NULL;
static GHashTable* g_numbers = NULL; // a line keeps its number when the menu changes while it is open
static guint32 g_revision = 1;

static void free_line(gpointer data) {
    Line* line = data;
    g_free(line->id);
    g_free(line->label);
    g_free(line);
}

static Line* find_line(gint32 number) {
    for (guint i = 0; i < g_lines->len; i++) {
        Line* line = g_ptr_array_index(g_lines, i);
        if (line->number == number) return line;
    }
    return NULL;
}

static gboolean has_children(gint32 number) {
    for (guint i = 0; i < g_lines->len; i++)
        if (((Line*)g_ptr_array_index(g_lines, i))->parent == number) return TRUE;
    return FALSE;
}

static GVariant* properties_of(gint32 number) {
    const Line* line = find_line(number);
    GVariantBuilder all;
    g_variant_builder_init(&all, G_VARIANT_TYPE("a{sv}"));
    if (line && !line->label) {
        g_variant_builder_add(&all, "{sv}", "type", g_variant_new_string("separator"));
    } else if (line) {
        // An underscore alone would underline the next letter.
        char** parts = g_strsplit(line->label, "_", -1);
        g_variant_builder_add(&all, "{sv}", "label", g_variant_new_take_string(g_strjoinv("__", parts)));
        g_strfreev(parts);
    }
    if (number == 0 || has_children(number)) g_variant_builder_add(&all, "{sv}", "children-display", g_variant_new_string("submenu"));
    return g_variant_builder_end(&all);
}

static GVariant* layout_of(gint32 number, gint32 depth) {
    GVariantBuilder children;
    g_variant_builder_init(&children, G_VARIANT_TYPE("av"));
    for (guint i = 0; depth != 0 && i < g_lines->len; i++) {
        const Line* line = g_ptr_array_index(g_lines, i);
        if (line->parent == number) g_variant_builder_add(&children, "v", layout_of(line->number, depth - 1));
    }
    return g_variant_new("(i@a{sv}av)", number, properties_of(number), &children);
}

static void happened(gint32 number, const char* event) {
    const Line* line = find_line(number);
    if (line && line->label && *line->id && strcmp(event, "clicked") == 0) g_on_action(line->id);
}

static void call(GDBusConnection* bus, const char* sender, const char* path, const char* interface, const char* method,
                 GVariant* arguments, GDBusMethodInvocation* answer, gpointer data) {
    (void)bus, (void)sender, (void)path, (void)interface, (void)data;
    GVariant* result = NULL;
    if (strcmp(method, "GetLayout") == 0) {
        gint32 number, depth;
        g_variant_get(arguments, "(iias)", &number, &depth, NULL);
        if (number != 0 && !find_line(number)) {
            g_dbus_method_invocation_return_error(answer, G_DBUS_ERROR, G_DBUS_ERROR_INVALID_ARGS, "No line %d", number);
            return;
        }
        result = g_variant_new("(u@(ia{sv}av))", g_revision, layout_of(number, depth));
    } else if (strcmp(method, "GetGroupProperties") == 0) {
        GVariantIter* numbers;
        GVariantBuilder all;
        gint32 number;
        g_variant_builder_init(&all, G_VARIANT_TYPE("a(ia{sv})"));
        g_variant_get(arguments, "(aias)", &numbers, NULL);
        if (g_variant_iter_n_children(numbers) == 0) { // all of them
            for (guint i = 0; i < g_lines->len; i++) {
                number = ((Line*)g_ptr_array_index(g_lines, i))->number;
                g_variant_builder_add(&all, "(i@a{sv})", number, properties_of(number));
            }
        }
        while (g_variant_iter_next(numbers, "i", &number))
            if (number == 0 || find_line(number)) g_variant_builder_add(&all, "(i@a{sv})", number, properties_of(number));
        g_variant_iter_free(numbers);
        result = g_variant_new("(a(ia{sv}))", &all);
    } else if (strcmp(method, "GetProperty") == 0) {
        gint32 number;
        const char* name;
        g_variant_get(arguments, "(i&s)", &number, &name);
        GVariant* all = g_variant_ref_sink(properties_of(number));
        GVariant* value = g_variant_lookup_value(all, name, NULL);
        g_variant_unref(all);
        if (!value) {
            g_dbus_method_invocation_return_error(answer, G_DBUS_ERROR, G_DBUS_ERROR_INVALID_ARGS, "No property %s", name);
            return;
        }
        result = g_variant_new("(v)", value);
        g_variant_unref(value);
    } else if (strcmp(method, "Event") == 0) {
        gint32 number;
        const char* event;
        g_variant_get(arguments, "(i&svu)", &number, &event, NULL, NULL);
        happened(number, event);
    } else if (strcmp(method, "EventGroup") == 0) {
        GVariantIter* events;
        gint32 number;
        const char* event;
        g_variant_get(arguments, "(a(isvu))", &events);
        while (g_variant_iter_next(events, "(i&svu)", &number, &event, NULL, NULL)) happened(number, event);
        g_variant_iter_free(events);
        result = g_variant_new("(ai)", NULL);
    } else if (strcmp(method, "AboutToShow") == 0) {
        result = g_variant_new("(b)", FALSE);
    } else if (strcmp(method, "AboutToShowGroup") == 0) {
        result = g_variant_new("(aiai)", NULL, NULL);
    } else if (strcmp(method, "Activate") == 0) {
        g_on_show(); // the desktops that do not open the menu with a left click
    }
    g_dbus_method_invocation_return_value(answer, result);
}

static GVariant* property(GDBusConnection* bus, const char* sender, const char* path, const char* interface, const char* name,
                          GError** error, gpointer data) {
    (void)bus, (void)sender, (void)path, (void)error, (void)data;
    if (strcmp(interface, MENU) == 0) {
        if (strcmp(name, "Version") == 0) return g_variant_new_uint32(3);
        if (strcmp(name, "IconThemePath") == 0) return g_variant_new("as", NULL);
        return g_variant_new_string(strcmp(name, "Status") == 0 ? "normal" : "ltr");
    }
    if (strcmp(name, "Category") == 0) return g_variant_new_string("ApplicationStatus");
    if (strcmp(name, "Id") == 0) return g_variant_new_string("ceroclient");
    if (strcmp(name, "Status") == 0) return g_variant_new_string("Active");
    if (strcmp(name, "WindowId") == 0) return g_variant_new_int32(0);
    if (strcmp(name, "IconName") == 0) return g_variant_new_string(g_icon);
    if (strcmp(name, "ItemIsMenu") == 0) return g_variant_new_boolean(TRUE);
    if (strcmp(name, "Menu") == 0) return g_variant_new_object_path(MENU_PATH);
    return g_variant_new_string("CeroClient"); // Title
}

static void registered(GObject* bus, GAsyncResult* result, gpointer data) {
    (void)data;
    GError* error = NULL;
    GVariant* answer = g_dbus_connection_call_finish(G_DBUS_CONNECTION(bus), result, &error);
    g_atomic_int_set(&g_shown, answer != NULL);
    if (answer) {
        g_variant_unref(answer);
        log_msg("success", "[TRAY] Icon shown\n");
    } else {
        log_msg("warn", "[TRAY] Refused: %s\n", error->message);
        g_error_free(error);
    }
}

// Also when the desktop starts again.
static void desktop_ready(GDBusConnection* bus, const char* name, const char* owner, gpointer data) {
    (void)owner, (void)data;
    g_dbus_connection_call(bus, name, "/StatusNotifierWatcher", WATCHER, "RegisterStatusNotifierItem", g_variant_new("(s)", g_name),
                           NULL, G_DBUS_CALL_FLAGS_NONE, -1, NULL, registered, NULL);
}

static void desktop_gone(GDBusConnection* bus, const char* name, gpointer data) {
    (void)bus, (void)name, (void)data;
    g_atomic_int_set(&g_shown, 0);
    log_msg("info", "[TRAY] This desktop does not show icons\n");
}

// The one of the installer, or beside the launcher.
static char* find_icon(void) {
    char* path = g_build_filename(g_get_user_data_dir(), "icons", "hicolor", "256x256", "apps", "ceroclient.png", NULL);
    if (access(path, F_OK) == 0) return path;
    g_free(path);
    char* program = g_file_read_link("/proc/self/exe", NULL);
    if (program) {
        char* folder = g_path_get_dirname(program);
        path = g_build_filename(folder, "icon.png", NULL);
        g_free(folder);
        g_free(program);
        if (access(path, F_OK) == 0) return path;
        g_free(path);
    }
    return g_strdup("applications-games");
}

static gpointer run(gpointer data) {
    (void)data;
    g_main_context_push_thread_default(g_context);
    GError* error = NULL;
    g_bus = g_bus_get_sync(G_BUS_TYPE_SESSION, NULL, &error);
    guint watch = 0, objects[2] = {0, 0};
    GDBusNodeInfo* node = NULL;
    if (!g_bus) {
        log_msg("warn", "[TRAY] No session bus: %s\n", error->message);
        g_error_free(error);
    } else {
        g_dbus_connection_set_exit_on_close(g_bus, FALSE);
        static const GDBusInterfaceVTable functions = {call, property, NULL, {0}};
        node = g_dbus_node_info_new_for_xml(INTERFACES, NULL);
        objects[0] = g_dbus_connection_register_object(g_bus, ITEM_PATH, node->interfaces[0], &functions, NULL, NULL, NULL);
        objects[1] = g_dbus_connection_register_object(g_bus, MENU_PATH, node->interfaces[1], &functions, NULL, NULL, NULL);
        // Before the watcher knows it.
        GVariant* named = g_dbus_connection_call_sync(g_bus, "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus",
                                                     "RequestName", g_variant_new("(su)", g_name, 4), NULL, G_DBUS_CALL_FLAGS_NONE, -1, NULL, NULL);
        if (named) g_variant_unref(named);
        watch = g_bus_watch_name_on_connection(g_bus, WATCHER, G_BUS_NAME_WATCHER_FLAGS_NONE, desktop_ready, desktop_gone, NULL, NULL);
    }
    // Without a bus too: it empties what tray_set_menu sends.
    g_main_loop_run(g_loop);

    if (g_bus) {
        g_bus_unwatch_name(watch);
        for (int i = 0; i < 2; i++)
            if (objects[i]) g_dbus_connection_unregister_object(g_bus, objects[i]);
        GVariant* freed = g_dbus_connection_call_sync(g_bus, "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus",
                                                     "ReleaseName", g_variant_new("(s)", g_name), NULL, G_DBUS_CALL_FLAGS_NONE, 1000, NULL, NULL);
        if (freed) g_variant_unref(freed);
        g_dbus_node_info_unref(node);
        g_clear_object(&g_bus);
    }
    g_main_context_pop_thread_default(g_context);
    return NULL;
}

static gboolean replace_menu(gpointer data) {
    g_ptr_array_unref(g_lines);
    g_lines = g_ptr_array_ref(data);
    for (guint i = 0; i < g_lines->len; i++) {
        Line* line = g_ptr_array_index(g_lines, i);
        // Until here, the parent is the place of its line, from 1. It comes before, so it already has its number.
        if (line->parent) line->parent = ((Line*)g_ptr_array_index(g_lines, line->parent - 1))->number;
        char* key = *line->id ? g_strdup_printf("%d %s", line->parent, line->id) : g_strdup_printf("%d #%u", line->parent, i);
        gint32 number = GPOINTER_TO_INT(g_hash_table_lookup(g_numbers, key));
        if (!number) {
            number = (gint32)g_hash_table_size(g_numbers) + 1;
            g_hash_table_insert(g_numbers, g_strdup(key), GINT_TO_POINTER(number));
        }
        g_free(key);
        line->number = number;
    }
    g_revision++;
    if (g_bus) g_dbus_connection_emit_signal(g_bus, NULL, MENU_PATH, MENU, "LayoutUpdated", g_variant_new("(ui)", g_revision, 0), NULL);
    return G_SOURCE_REMOVE;
}

static void drop_menu(gpointer data) { g_ptr_array_unref(data); }

void tray_set_menu(const TrayItem* items, size_t count) {
    if (!g_thread) return;
    GPtrArray* lines = g_ptr_array_new_with_free_func(free_line);
    for (size_t i = 0; i < count; i++) {
        Line* line = g_new0(Line, 1);
        line->id = g_strdup(items[i].id ? items[i].id : "");
        line->label = g_strdup(items[i].label);
        for (size_t before = i; before > 0 && items[i].depth > 0; before--) {
            if (items[before - 1].depth < items[i].depth) {
                line->parent = (gint32)before;
                break;
            }
        }
        g_ptr_array_add(lines, line);
    }
    g_main_context_invoke_full(g_context, G_PRIORITY_DEFAULT, replace_menu, lines, drop_menu);
}

void tray_start(tray_show_cb on_show, tray_action_cb on_action) {
    if (g_thread) return;
    g_on_show = on_show;
    g_on_action = on_action;
    g_name = g_strdup_printf("org.kde.StatusNotifierItem-%d-1", (int)getpid());
    g_icon = find_icon();
    g_lines = g_ptr_array_new_with_free_func(free_line);
    g_numbers = g_hash_table_new_full(g_str_hash, g_str_equal, g_free, NULL);
    g_context = g_main_context_new();
    g_loop = g_main_loop_new(g_context, FALSE);
    g_thread = g_thread_new("tray", run, NULL);
}

int tray_is_shown(void) { return g_atomic_int_get(&g_shown); }

static gboolean quit(gpointer data) {
    (void)data;
    g_main_loop_quit(g_loop);
    return G_SOURCE_REMOVE;
}

void tray_shutdown(void) {
    if (!g_thread) return;
    // Not directly: the loop may not run yet.
    GSource* source = g_idle_source_new();
    g_source_set_callback(source, quit, NULL, NULL);
    g_source_attach(source, g_context);
    g_source_unref(source);
    g_thread_join(g_thread);
    g_thread = NULL;
    g_atomic_int_set(&g_shown, 0);
    g_main_loop_unref(g_loop);
    g_main_context_unref(g_context);
    g_ptr_array_unref(g_lines);
    g_hash_table_unref(g_numbers);
    g_free(g_name);
    g_free(g_icon);
}

#endif
