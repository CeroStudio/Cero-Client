#ifndef CERO_LAUNCH_CLASS_CACHE_H
#define CERO_LAUNCH_CLASS_CACHE_H

#include "../config/config.h"

/* Java can keep the libraries of the game already prepared in a file ("class data sharing"), and start faster.
   The first game lists its classes, the file is made when it closes, and the next games use it. */
typedef struct {
    int  recording;
    char* classpath; /* a copy: another game may start before this one closes */
    char option[MAX_PATH_SIZE + 64]; /* for the command of the game, empty if there is none */
    char key[32];
    char list[MAX_PATH_SIZE];
    char archive[MAX_PATH_SIZE];
    char stamp[MAX_PATH_SIZE];
} ClassCache;

void class_cache_prepare(ClassCache* cache, const char* client_dir, const char* version,
                         int java_major, const char* classpath);

/* After the game closed. Takes a few seconds the first time. */
void class_cache_finish(ClassCache* cache, const char* java_exe, long ram_mb);

#endif
