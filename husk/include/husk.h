/* Husk UI: native interface library. The screens are XML files.
 *
 * Every function can be called from any thread, except husk_run which keeps the main thread.
 * Texts are UTF-8. Functions returning an int give 1, or 0 with the reason in the log. */
#ifndef HUSK_H
#define HUSK_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* The library and the application must agree on it: see husk_abi. */
#define HUSK_ABI 2

typedef struct Husk Husk;

/* Husk copies the data during the call. */
typedef void (*HuskGive)(void* target, const uint8_t* data, size_t size);

typedef struct {
    void* user;
    /* Gives the content of a file of the application. Returns 0 if it does not exist.
     * Must not call Husk back. */
    int (*read)(void* user, const char* path, HuskGive give, void* target);
    /* "click", "menu" (right click), "change", "submit", "escape", "close", "top" (the player scrolled
     * a list to its start), "focus" ("true" or "false" in value), and "enter" or "leave" for the mouse on a popup.
     * Main thread. */
    void (*event)(void* user, const char* kind, const char* id, const char* value);
    void (*log)(void* user, const char* message);
} HuskHost;

uint32_t husk_abi(void);
Husk* husk_create(const HuskHost* host, const char* title, int width, int height);
/* A small window above all the applications, in the bottom right corner of the screen. It has its own theme,
 * layout and events, the height of its content, and never takes the keyboard. husk_show and husk_hide open and
 * close it, one at a time. The main window must run. */
Husk* husk_popup(const Husk* husk, const HuskHost* host, int width);
void husk_destroy(Husk* husk);

/* Shows the window until husk_quit. */
int husk_run(const Husk* husk);
void husk_quit(const Husk* husk);
void husk_show(const Husk* husk);
void husk_hide(const Husk* husk);
void husk_minimize(const Husk* husk);
/* Calls the function on the main thread. */
void husk_post(const Husk* husk, void (*call)(void* user), void* user);

int husk_load_theme(const Husk* husk, const char* path);
int husk_set_color(const Husk* husk, const char* name, const char* value);
int husk_load(const Husk* husk, const char* path);

/* Adds a copy of a template. Its elements are named "key/id". */
int husk_add(const Husk* husk, const char* parent, const char* template_id, const char* key);
int husk_remove(const Husk* husk, const char* id);
int husk_clear(const Husk* husk, const char* id);
/* "text", "hidden", "active", "disabled", "value", "src", "focus", "scroll" ("start", "end" or the id of an element),
 * "submit" (like the Enter key), or any attribute of the XML. */
int husk_set(const Husk* husk, const char* id, const char* name, const char* value);
int husk_value(const Husk* husk, const char* id, HuskGive give, void* target);
/* PNG, JPEG, GIF, WebP or BMP. Without data, the picture is forgotten. If its longest side has more pixels
 * than max_side, it is reduced, except if max_side is 0. */
int husk_set_picture(const Husk* husk, const char* name, const uint8_t* data, size_t size, uint32_t max_side);
/* A model for the scenes: a glTF file in one piece (.glb), or a scenery made of blocks (JSON, see husk/README.md).
 * Without data, the model is forgotten. */
int husk_set_model(const Husk* husk, const char* name, const uint8_t* data, size_t size);
/* Puts a text in the clipboard. */
void husk_copy(const Husk* husk, const char* text);

int husk_add_language(const Husk* husk, const char* code, const char* path);
/* An empty code follows the system. */
int husk_set_language(const Husk* husk, const char* code);
int husk_language(const Husk* husk, HuskGive give, void* target);
/* One call per language: "fr-fr\nFrançais (France)". */
int husk_languages(const Husk* husk, HuskGive give, void* target);
int husk_translate(const Husk* husk, const char* key, HuskGive give, void* target);

/* Gives a picture again as a PNG whose longest side is at most "max". Works on any thread, without a window. */
int husk_shrink(const uint8_t* data, size_t size, int max, HuskGive give, void* target);

/* Clicks in the middle of an element. Returns 0 if it cannot be clicked: for the tests. */
int husk_click(const Husk* husk, const char* id);
/* Draws the interface in a PNG file, without window: for the tests. */
int husk_snapshot(const Husk* husk, const char* path, int width, int height, float scale);

#ifdef __cplusplus
}
#endif

#endif
