#ifndef CERO_SETTINGS_H
#define CERO_SETTINGS_H

/* Choices of the player, in settings.json. Read again at each call: the interface can change them at any time. */
long setting_number(const char* key, long fallback);
int setting_enabled(const char* key, int fallback);
/* To free. NULL if there is none. */
char* setting_text(const char* key);

#endif
