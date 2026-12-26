#ifndef CERO_RAM_H
#define CERO_RAM_H

/* Memory given to the game, chosen in the settings. */
long get_configured_ram_mb(void);
/* The most that can be given to it. */
long max_ram_mb(void);

#endif
