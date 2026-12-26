#ifndef CERO_NATIVE_H
#define CERO_NATIVE_H

#ifdef __cplusplus
extern "C" {
#endif

/* Shows the native interface until the player quits.
 * Returns 0 if it cannot start: the web interface is then used. */
int native_ui_run(void);

#ifdef __cplusplus
}
#endif

#endif
