/* The program of ~/Applications/CeroClient.app: it becomes the bootstrapper, which updates itself outside of the
 * application, so that the signature of the application stays valid. */
#include <pwd.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

int main(void) {
    const char* home = getenv("HOME");
    const struct passwd* user = home ? NULL : getpwuid(getuid());
    char folder[1024], program[1100];
    if (!home && user) home = user->pw_dir;
    if (!home) return 1;
    snprintf(folder, sizeof folder, "%s/.ceroclient", home);
    snprintf(program, sizeof program, "%s/ceroclient-bootstrapper", folder);
    if (chdir(folder) == 0) execl(program, program, (char*)NULL);
    perror(program);
    return 1;
}
