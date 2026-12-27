## Husk UI (husk/include/husk.h), linked in the installer: nothing else is on the computer yet.

type
  Husk* = pointer
  Give* = proc (target: pointer, data: pointer, size: csize_t) {.cdecl.}
  HuskHost* {.bycopy.} = object
    user*: pointer
    read*: proc (user: pointer, path: cstring, give: Give, target: pointer): cint {.cdecl.}
    event*: proc (user: pointer, kind, id, value: cstring) {.cdecl.}
    log*: proc (user: pointer, message: cstring) {.cdecl.}

{.push importc, cdecl.}
proc husk_create*(host: ptr HuskHost, title: cstring, width, height: cint): Husk
proc husk_run*(husk: Husk): cint
proc husk_quit*(husk: Husk)
proc husk_hide*(husk: Husk)
proc husk_minimize*(husk: Husk)
proc husk_load_theme*(husk: Husk, path: cstring): cint
proc husk_load*(husk: Husk, path: cstring): cint
proc husk_set*(husk: Husk, id, name, value: cstring): cint
proc husk_set_picture*(husk: Husk, name: cstring, data: cstring, size: csize_t, maxSide: uint32): cint
proc husk_add_language*(husk: Husk, code, path: cstring): cint
proc husk_set_language*(husk: Husk, code: cstring): cint
{.pop.}
