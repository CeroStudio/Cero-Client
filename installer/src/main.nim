## Window of the installer. Its interface is in ../assets, and the rest is the one of the launcher.

import std/[atomics, os, strutils]
import husk, setup

const
  shared = "../../assets/"
  files = {
    "window.xml": staticRead("../assets/window.xml"),
    "ui/theme.xml": staticRead(shared & "ui/theme.xml"),
    "ui/fonts/PlusJakartaSans-SemiBold.ttf": staticRead(shared & "ui/fonts/PlusJakartaSans-SemiBold.ttf"),
    "ui/fonts/PlusJakartaSans-ExtraBold.ttf": staticRead(shared & "ui/fonts/PlusJakartaSans-ExtraBold.ttf"),
    "ui/icons/minus.svg": staticRead(shared & "ui/icons/minus.svg"),
    "ui/icons/close.svg": staticRead(shared & "ui/icons/close.svg")}
  pictures = {
    "logo-tint": staticRead(shared & "ui/img/logo-tint-mask.png"),
    "logo-shade": staticRead(shared & "ui/img/logo-shade.png"),
    "logo-highlight": staticRead(shared & "ui/img/logo-highlight.png")}
  buttons = ["quit", "cancel", "uninstall", "remove", "install", "reinstall", "retry"]
  longest = 150  # Characters of the detail: three lines.

type Task = enum taskInstall, taskRemove

var
  window: Husk
  worker: Thread[Task]
  working, closed: Atomic[bool]
  last: Task

proc note(text: string) =
  try:
    stderr.writeLine(text)
  except IOError:
    discard  # Windows gives no output to a program with windows.

proc set(id, name, value: string) =
  discard husk_set(window, id.cstring, name.cstring, value.cstring)

proc hide(id: string, hidden: bool) = set(id, "hidden", $hidden)

proc message(title, text: string, choices: openArray[string], detail = "") =
  set("title", "tr", title)
  set("text", "tr", text)
  set("detail", "text", if detail.len > longest: detail[0 ..< longest] & "…" else: detail)
  hide("detail", detail.len == 0)
  for button in buttons:
    hide(button, button notin choices)
  hide("work", true)
  hide("message", false)
  hide("actions", false)

proc welcome() =
  if not supported:
    message("title.problem", "problem.system", ["quit"], hostOS & " " & hostCPU)
  elif isInstalled():
    message("title.installed", "text.installed", ["uninstall", "reinstall"], folder())
  else:
    message("title.install", "text.install", ["install"], folder())

proc askRemoval() = message("title.remove", "text.remove", ["cancel", "remove"])

proc step(key: string) =
  set("step", "tr", key)
  hide("message", true)
  hide("actions", true)
  hide("work", false)

proc work(task: Task) {.thread.} =
  {.cast(gcsafe).}:
    proc progress(part: float) {.gcsafe.} =
      if closed.load:
        raise newException(ClosedError, "")
      {.cast(gcsafe).}: set("bar", "value", formatFloat(part, ffDecimal, 4))

    proc installing(part: float) {.gcsafe.} =
      progress(part)
      {.cast(gcsafe).}: step("step.install")

    proc failed(text: string, e: ref Exception) =
      note(e.msg)
      message("title.problem", text, ["quit", "retry"], e.msg)

    try:
      if task == taskInstall:
        step("step.download")
        install(progress, installing)
        if not closed.load:
          start()
        husk_quit(window)
      else:
        uninstall()
        message("title.removed", "text.removed", ["quit"], data())
    except ClosedError:
      discard
    except DamagedError as e:
      failed("problem.damaged", e)
    except NetworkError as e:
      failed("problem.network", e)
    except CatchableError as e:
      failed("problem.files", e)
    working.store(false)
    if closed.load:
      husk_quit(window)

proc begin(task: Task) =
  if working.exchange(true):
    return
  if worker.running:
    joinThread(worker)
  last = task
  createThread(worker, work, task)

proc close() =
  # A download stops by itself, and a file being written is finished first.
  closed.store(true)
  husk_hide(window)
  if not working.load:
    husk_quit(window)

proc read(user: pointer, path: cstring, give: Give, target: pointer): cint {.cdecl.} =
  for group in [@files, languages]:
    for (name, content) in group:
      if name == $path or "lang/" & name & ".json" == $path:
        give(target, content.cstring, content.len.csize_t)
        return 1

proc event(user: pointer, kind, id, value: cstring) {.cdecl.} =
  if kind == "close":
    close()
  elif kind == "click":
    case $id
    of "close", "quit": close()
    of "minimize": husk_minimize(window)
    of "install", "reinstall": begin(taskInstall)
    of "uninstall": askRemoval()
    of "cancel": welcome()
    of "remove": begin(taskRemove)
    of "retry": begin(last)

proc log(user: pointer, message: cstring) {.cdecl.} =
  note($message)

proc main(): int =
  let removal = paramCount() > 0 and paramStr(1) == "--uninstall"
  when defined(windows):
    if removal and leave():
      return 0
  var host = HuskHost(read: read, event: event, log: log)
  window = husk_create(addr host, "CeroClient", 420, 320)
  if window == nil:
    note("CeroClient needs a graphical session.")
    return 1
  for (code, _) in languages:
    discard husk_add_language(window, code.cstring, ("lang/" & code & ".json").cstring)
  discard husk_set_language(window, "")
  if husk_load_theme(window, "ui/theme.xml") == 0 or husk_load(window, "window.xml") == 0:
    return 1
  for (name, png) in pictures:
    discard husk_set_picture(window, name.cstring, png.cstring, png.len.csize_t, 0)
  if removal and isInstalled(): askRemoval() else: welcome()
  if husk_run(window) == 0: 1 else: 0

quit(main())
