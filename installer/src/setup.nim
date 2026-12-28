## Installs and removes CeroClient, for the current user only. The bootstrapper downloads the launcher itself.

import std/[os, osproc, streams, strutils]
import archive
when not defined(macosx) and not defined(windows):
  import std/json
const systemCurl = defined(macosx) or defined(curl)  # Elsewhere, only to test it.
when defined(windows):
  import windows
elif systemCurl:
  import download as curl
else:
  import std/httpclient

const codes = [
    "cs-cz", "de-de", "en-us", "es-es", "fr-fr", "hu-hu", "id-id", "it-it", "ja-jp", "ko-kr", "nl-nl",
    "pl-pl", "pt-br", "ro-ro", "ru-ru", "sv-se", "tr-tr", "uk-ua", "vi-vn", "zh-cn"]

proc translations(): seq[(string, string)] {.compileTime.} =
  for code in codes:
    result.add((code, staticRead("../assets/lang/" & code & ".json")))

const
  releases {.strdefine.} = "https://github.com/CeroStudio/Cero-Client/releases/latest/download"
  system = when defined(linux): "linux" elif defined(freebsd): "freebsd" elif defined(macosx): "macos" elif defined(windows): "windows" else: ""
  processor = when defined(amd64): "x86_64" elif defined(arm64): "arm64" else: ""
  supported* = system != "" and processor != ""
  package = "CeroClient-bootstrapper-" & system & "-" & processor & ".zip"
  bootstrapper = "ceroclient-bootstrapper".addFileExt(ExeExt)
  executable = {fpUserRead, fpUserWrite, fpUserExec, fpGroupRead, fpGroupExec, fpOthersRead, fpOthersExec}
  icon = when defined(windows): staticRead("../../assets/favicon.ico") else: staticRead("../assets/logo.png")
  languages* = translations()

type
  NetworkError* = object of CatchableError
  DamagedError* = object of CatchableError
  ClosedError* = object of CatchableError
  Progress* = proc (part: float) {.gcsafe.}  ## Raises ClosedError to stop.

when defined(windows):
  proc folder*(): string = getEnv("LOCALAPPDATA") / "CeroClient"
  proc data*(): string = getEnv("APPDATA") / ".ceroclient"  ## Where the launcher and the player have their files.
else:
  proc folder*(): string = getHomeDir() / ".ceroclient"
  proc data*(): string = folder()

proc isInstalled*(): bool =
  result = fileExists(folder() / bootstrapper)
  when defined(windows):
    result = result or registered().len > 0  # The previous installer let the player choose the folder.

proc run(program: string, args: varargs[string]): string =
  ## What it prints, or nothing if it is absent or fails.
  let path = findExe(program)
  if path.len == 0:
    return ""
  try:
    let process = startProcess(path, args = args, options = {poStdErrToStdOut})
    defer: process.close()
    let output = process.outputStream.readAll()
    if process.waitForExit() == 0:
      result = output
  except OSError, IOError:
    discard

when not defined(windows):
  proc sha256File(path: string): string =
    for output in [run("sha256sum", path), run("sha256", "-q", path), run("shasum", "-a", "256", path)]:
      if output.len > 0:
        # sha256sum starts the line with "\" when the path has special characters.
        return output.splitWhitespace()[0].strip(chars = {'\\'}).toLowerAscii()
    raise newException(OSError, "sha256sum")

proc download(name: string, progress: Progress): string =
  const agent = "CeroClient-Installer"
  try:
    when systemCurl or defined(windows):
      result = fetch(releases & "/" & name, agent, progress)
    else:
      let client = newHttpClient(userAgent = agent, timeout = 20_000)
      defer: client.close()
      client.onProgressChanged = proc (total, done, speed: BiggestInt) {.closure, gcsafe.} =
        progress(if total > 0: done.float / total.float else: 0.0)
      result = client.getContent(releases & "/" & name)
  except ClosedError:
    raise
  except CatchableError as e:
    raise newException(NetworkError, name & ": " & e.msg)

proc wantedHash(checksums: string): string =
  for line in checksums.splitLines():
    let parts = line.splitWhitespace()
    if parts.len >= 2 and parts[1].strip(chars = {'*'}, trailing = false) == package:
      return parts[0].toLowerAscii()
  raise newException(DamagedError, "checksums.txt: " & package)

when defined(windows):
  const
    old = ".cero-old"  # Like the bootstrapper: a program that runs cannot be deleted, but it can be moved.
    uninstaller = "uninstall.exe"

  proc replace(source, target: string) =
    if fileExists(target) and not tryRemoveFile(target):
      removeFile(target & old)
      moveFile(target, target & old)
    moveFile(source, target)

  proc removeProgram(place: string) =
    ## Only our files: the previous installer accepted any folder, even with something else in it.
    for name in [bootstrapper, uninstaller, "husk.dll", "icon.ico", "bootstrapper.zip"]:
      removeFile(place / name)
    for pattern in ["CeroClient-bootstrapper-*", "*" & old]:
      for path in walkFiles(place / pattern):
        removeFile(path)
    removeEmpty(place)

  proc addShortcuts() =
    let previous = registered()
    writeFile(folder() / "icon.ico", icon)
    copyFile(getAppFilename(), folder() / uninstaller & ".new")
    replace(folder() / uninstaller & ".new", folder() / uninstaller)
    removeShortcuts()
    addShortcuts(folder(), folder() / bootstrapper, folder() / "icon.ico")
    register(folder(), folder() / "icon.ico", folder() / uninstaller)
    if previous.len > 0 and cmpPaths(previous, folder()) != 0:
      try:
        removeProgram(previous)
      except OSError:
        discard  # No longer used.

  proc uninstall*() =
    ## The accounts, the settings and the instances stay.
    # First, so that nothing is missing if the launcher is open.
    removeFile(data() / "CeroClient.exe")
    # Not "CeroClient-*.zip*": on Windows, walkFiles wants exactly the extension that it is given.
    for pattern in ["*.dll", "*" & old, "CeroClient-*", "CeroClient_*"]:
      for path in walkFiles(data() / pattern):
        removeFile(path)
    for name in ["assets.dat", "LICENSE", "THIRD_PARTY_LICENSES.txt"]:
      removeFile(data() / name)
    let previous = registered()
    removeProgram(folder())
    if previous.len > 0 and cmpPaths(previous, folder()) != 0:
      removeProgram(previous)
    removeShortcuts()
    unregister()

  proc leave*(): bool =
    ## Starts again from the temporary folder, because the installed uninstaller cannot delete itself.
    for path in walkFiles(getTempDir() / "CeroClient-uninstall-*.exe"):
      discard tryRemoveFile(path)
    # A program that runs also keeps its current folder.
    setCurrentDir(getTempDir())
    if cmpPaths(getAppDir(), folder()) != 0:
      return false
    let copy = getTempDir() / "CeroClient-uninstall-" & $getCurrentProcessId() & ".exe"
    copyFile(getAppFilename(), copy)
    startProcess(copy, workingDir = getTempDir(), args = ["--uninstall"], options = {}).close()
    true

elif defined(macosx):
  const
    plist = staticRead("../macos/client.plist")
    logo = staticRead("../macos/logo.icns")
    starter = staticRead("../macos/starter")

  proc application(): string = getHomeDir() / "Applications" / "CeroClient.app"

  proc addShortcuts() =
    ## Written by us and not downloaded by a browser: macOS opens it without a warning.
    let contents = application() / "Contents"
    removeDir(application())
    createDir(contents / "MacOS")
    createDir(contents / "Resources")
    writeFile(contents / "Info.plist", plist)
    writeFile(contents / "Resources" / "logo.icns", logo)
    writeFile(contents / "MacOS" / "ceroclient", starter)
    setFilePermissions(contents / "MacOS" / "ceroclient", executable)

  proc removeShortcuts() = removeDir(application())

  proc start*() =
    # As a click on its icon does.
    let opened = startProcess("/usr/bin/open", args = [application()], options = {poParentStreams})
    defer: opened.close()
    if opened.waitForExit() != 0:
      raise newException(OSError, application())

else:
  proc dataHome(): string =
    result = getEnv("XDG_DATA_HOME")
    if not result.isAbsolute:
      result = getHomeDir() / ".local" / "share"

  proc menuFile(): string = dataHome() / "applications" / "ceroclient.desktop"
  proc iconFile(): string = dataHome() / "icons" / "hicolor" / "256x256" / "apps" / "ceroclient.png"
  proc linkFile(): string = getHomeDir() / ".local" / "bin" / "ceroclient"

  proc quoted(path: string): string =
    ## As the .desktop files want it.
    result = "\""
    for c in path:
      case c
      of '"', '`', '$': result.add("\\\\" & c)
      of '\\': result.add("\\\\\\\\")
      of '%': result.add("%%")
      else: result.add(c)
    result.add("\"")

  proc addToMenu() =
    createDir(iconFile().parentDir)
    writeFile(iconFile(), icon)
    var lines = @["[Desktop Entry]", "Type=Application", "Version=1.0", "Name=CeroClient"]
    for (code, content) in languages:
      let comment = parseJson(content)["comment"].getStr()
      lines.add((if code == "en-us": "Comment=" else: "Comment[" & code[0 .. 1] & "]=") & comment)
    lines.add(["Exec=" & quoted(folder() / bootstrapper), "Icon=" & iconFile(), "Terminal=false",
               "Categories=Game;", "StartupNotify=true", "StartupWMClass=CeroClient", "Keywords=Cero;Minecraft;", ""])
    createDir(menuFile().parentDir)
    writeFile(menuFile(), lines.join("\n"))

  proc refreshMenu() =
    # Some desktops only look at these caches.
    discard run("update-desktop-database", menuFile().parentDir)
    discard run("gtk-update-icon-cache", "-f", "-t", dataHome() / "icons" / "hicolor")

  proc removeLink() =
    if symlinkExists(linkFile()) and expandSymlink(linkFile()) == folder() / bootstrapper:
      removeFile(linkFile())

  proc addShortcuts() =
    addToMenu()
    try:
      createDir(linkFile().parentDir)
      removeLink()
      if not fileExists(linkFile()) and not symlinkExists(linkFile()):
        createSymlink(folder() / bootstrapper, linkFile())
    except OSError:
      discard  # Only useful in a terminal.
    refreshMenu()

  proc removeShortcuts() =
    removeFile(menuFile())
    removeFile(iconFile())
    removeLink()
    refreshMenu()

when not defined(macosx):
  proc start*() =
    startProcess(folder() / bootstrapper, workingDir = folder(), options = {poDaemon, poParentStreams}).close()

when not defined(windows):
  proc replace(source, target: string) = moveFile(source, target)

proc install*(progress, installing: Progress) =
  let hash = wantedHash(download("checksums.txt", proc (part: float) {.gcsafe.} = progress(0)))
  let content = download(package, progress)
  createDir(folder())
  let archive = folder() / package & ".part"
  let fresh = folder() / package & ".new"
  defer:
    removeFile(archive)
    removeDir(fresh)
  writeFile(archive, content)
  let found = when defined(windows): sha256(content) else: sha256File(archive)
  if found != hash:
    raise newException(DamagedError, package)
  installing(1)

  removeDir(fresh)
  createDir(fresh)
  let files = extractZip(archive, fresh)
  if bootstrapper notin files:
    raise newException(DamagedError, package & ": " & bootstrapper)
  setFilePermissions(fresh / bootstrapper, executable)
  for file in files:
    # Even if the previous one is running.
    replace(fresh / file, folder() / file)
  # So that the bootstrapper knows that it is up to date.
  writeFile(folder() / package & ".sha256", hash)

  addShortcuts()

when not defined(windows):
  proc uninstall*() =
    ## The accounts, the settings and the instances stay.
    for name in [bootstrapper, "CeroClient", "libhusk.so", "libhusk.dylib", "assets.dat", "LICENSE", "THIRD_PARTY_LICENSES.txt", "ceroclient.ico", "no-file-picker"]:
      removeFile(folder() / name)
    for pattern in ["CeroClient-*.zip", "CeroClient-*.zip.sha256"]:
      for path in walkFiles(folder() / pattern):
        removeFile(path)
    removeShortcuts()
