## Windows: downloads, shortcuts and the entry of the installed applications.

import std/[os, strutils]

{.compile: "../windows/system.c".}
{.passL: "-lwinhttp -lbcrypt -lole32 -lshell32 -luuid -ladvapi32".}

type Transfer = object
  content: string
  moved: proc (part: float) {.gcsafe.}
  stopped: ref CatchableError

{.push header: "system.h".}
proc cero_download(address, agent: cstring, give, moved, target: pointer): culong {.importc.}
proc cero_sha256(data: cstring, size: csize_t, hash: ptr char): culong {.importc.}
proc cero_shortcut(path, program, folder, icon: cstring): culong {.importc.}
proc cero_folder(name: cstring, path: ptr char, size: cint): culong {.importc.}
proc cero_register(folder, icon, uninstall: cstring): culong {.importc.}
proc cero_registered(folder: ptr char, size: cint): culong {.importc.}
proc cero_unregister(): culong {.importc.}
{.pop.}

proc check(code: culong, what: string) =
  if code != 0:
    raise newException(OSError, what & ": " & (if code < 0x10000: $code else: "0x" & toHex(code.int64, 8)))

proc receive(transfer: ptr Transfer, data: pointer, size: csize_t) {.cdecl.} =
  let start = transfer.content.len
  transfer.content.setLen(start + size.int)
  copyMem(addr transfer.content[start], data, size)

proc advance(transfer: ptr Transfer, part: cdouble): cint {.cdecl.} =
  # An exception cannot go through C.
  try:
    transfer.moved(part)
  except CatchableError as e:
    transfer.stopped = e
    return 1

proc fetch*(address, agent: string, moved: proc (part: float) {.gcsafe.}): string =
  ## Raises OSError, or what `moved` raises to stop.
  var transfer = Transfer(moved: moved)
  let code = cero_download(address.cstring, agent.cstring, cast[pointer](receive), cast[pointer](advance), addr transfer)
  if transfer.stopped != nil:
    raise transfer.stopped
  check(code, "WinHTTP")
  transfer.content

proc sha256*(content: string): string =
  var hash: array[65, char]
  check(cero_sha256(content.cstring, content.len.csize_t, addr hash[0]), "BCrypt")
  $cast[cstring](addr hash)

proc removeEmpty*(folder: string) =
  ## Never what the player put in it.
  if dirExists(folder):
    for _ in walkDir(folder):
      return
    removeDir(folder)

proc place(name: string): string =
  var path: array[2048, char]
  check(cero_folder(name.cstring, addr path[0], path.len.cint), name)
  $cast[cstring](addr path)

proc shortcuts(): array[2, string] =
  [place("desktop") / "CeroClient.lnk", place("programs") / "CeroClient.lnk"]

proc addShortcuts*(folder, program, icon: string) =
  for path in shortcuts():
    check(cero_shortcut(path.cstring, program.cstring, folder.cstring, icon.cstring), path)

proc removeShortcuts*() =
  for path in shortcuts():
    removeFile(path)
  # The folder that the previous installer made.
  let old = place("programs") / "CeroClient"
  for name in ["CeroClient.lnk", "uninstaller.lnk"]:
    removeFile(old / name)
  removeEmpty(old)

proc register*(folder, icon, uninstaller: string) =
  check(cero_register(folder.cstring, icon.cstring, ("\"" & uninstaller & "\" --uninstall").cstring), "registry")

proc registered*(): string =
  ## The folder of the previous installation, or nothing.
  var path: array[2048, char]
  if cero_registered(addr path[0], path.len.cint) == 0:
    result = $cast[cstring](addr path)

proc unregister*() = check(cero_unregister(), "registry")
