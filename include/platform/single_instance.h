#ifndef SINGLE_INSTANCE_H
#define SINGLE_INSTANCE_H

#ifdef _WIN32
#include <windows.h>

#define CERO_MSG_SHOW (WM_APP + 100)
// Hidden window of the native interface.
#define CERO_TRAY_CLASS "CeroClientTray"
#endif

int single_instance_check(void);
void single_instance_release(void);
void single_instance_write_port(int port);   

#endif
