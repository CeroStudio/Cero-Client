#ifndef CERO_BRIDGE_H
#define CERO_BRIDGE_H

#ifdef __cplusplus
extern "C" {
#endif

void bridge_start(void);

/* One line, from any thread. Ignored without a game that gave the key. */
void bridge_send_to_game(const char* message);

const char* bridge_get_player_name(void);

const char* bridge_get_mc_head_key(void);

#ifdef __cplusplus
}
#endif

#endif
