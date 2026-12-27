#ifndef CERO_NATIVE_H
#define CERO_NATIVE_H

#ifdef __cplusplus
extern "C" {
#endif

/* Shows the interface until the player quits. Returns 0 if it cannot start, after telling the player. */
int native_ui_run(void);
/* Brings the window back, from any thread. */
void native_ui_show(void);
/* What the game asks about the friends, in JSON. NULL when it stops. From any thread. */
void native_ui_game(const char* request);

#ifdef __cplusplus
}
#endif

#endif
