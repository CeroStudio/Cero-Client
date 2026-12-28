#include "../../include/config/ram.h"
#include "../../include/config/settings.h"
#include "../../include/utils/sysmem.h"

#define MIN_RAM_MB     512
#define DEFAULT_RAM_MB 2048

/* What the game can take: the system keeps 15 %, and at least 1 GB. */
long max_ram_mb(void) {
    long total_mb = sysmem_total_mb();
    if (total_mb <= 0) return 4096;
    long reserve = total_mb / 100 * 15;
    if (reserve < 1024) reserve = 1024;
    long max_mb = total_mb - reserve;
    return max_mb < MIN_RAM_MB ? MIN_RAM_MB : max_mb;
}

long get_configured_ram_mb(void) {
    long ram_mb = setting_number("ram", DEFAULT_RAM_MB);
    long max_mb = max_ram_mb();
    if (ram_mb < MIN_RAM_MB) return MIN_RAM_MB;
    return ram_mb > max_mb ? max_mb : ram_mb;
}
