## Installs and removes CeroClient, for the current user only. The bootstrapper downloads the launcher itself.

import std/[os, osproc, streams, strutils]
import archive
when not defined(macosx):
  import std/json
const systemCurl = defined(macosx) or defined(curl)  # Elsewhere, only to test it.
when systemCurl:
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
  system = when defined(linux): "linux" elif defined(freebsd): "freebsd" elif defined(macosx): "macos" else: ""
  processor = when defined(amd64): "x86_64" elif defined(arm64): "arm64" else: ""
  supported* = system != "" and processor != ""
  package = "CeroClient-bootstrapper-" & system & "-" & processor & ".zip"
  bootstrapper = "ceroclient-bootstrapper"
  executable = {fpUserRead, fpUserWrite, fpUserExec, fpGroupRead, fpGroupExec, fpOthersRead, fpOthersExec}
  icon = staticRead("../assets/logo.png")
  languages* = translations()

type
  NetworkError* = object of CatchableError
  DamagedError* = object of CatchableError
  ClosedError* = object of CatchableError
  Progress* = proc (part: float) {.gcsafe.}  ## Raises ClosedError to stop.

proc folder*(): string = getHomeDir() / ".ceroclient"

proc isInstalled*(): bool = fileExists(folder() / bootstrapper)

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

proc sha256(path: string): string =
  for output in [run("sha256sum", path), run("sha256", "-q", path), run("shasum", "-a", "256", path)]:
    if output.len > 0:
      # sha256sum starts the line with "\" when the path has special characters.
      return output.splitWhitespace()[0].strip(chars = {'\\'}).toLowerAscii()
  raise newException(OSError, "sha256sum")

proc download(name: string, progress: Progress): string =
  const agent = "CeroClient-Installer"
  try:
    when systemCurl:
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

when defined(macosx):
  proc application(): string = getHomeDir() / "Applications" / "CeroClient.app"

  proc addShortcuts() =
    ## Written by us and not downloaded by a browser: macOS opens it without a warning.
    let contents = application() / "Contents"
    removeDir(application())
    createDir(contents / "MacOS")
    createDir(contents / "Resources")
    writeFile(contents / "Info.plist", staticRead("../macos/client.plist"))
    writeFile(contents / "Resources" / "logo.icns", staticRead("../macos/logo.icns"))
    writeFile(contents / "MacOS" / "ceroclient", staticRead("../macos/starter"))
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

  proc start*() =
    startProcess(folder() / bootstrapper, workingDir = folder(), options = {poDaemon, poParentStreams}).close()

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
  if sha256(archive) != hash:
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
    moveFile(fresh / file, folder() / file)
  # So that the bootstrapper knows that it is up to date.
  writeFile(folder() / package & ".sha256", hash)

  addShortcuts()

proc uninstall*() =
  ## The accounts, the settings and the instances stay.
  for name in [bootstrapper, "CeroClient", "libhusk.so", "libhusk.dylib", "assets.dat", "LICENSE", "THIRD_PARTY_LICENSES.txt", "ceroclient.ico"]:
    removeFile(folder() / name)
  for pattern in ["CeroClient-*.zip", "CeroClient-*.zip.sha256"]:
    for path in walkFiles(folder() / pattern):
      removeFile(path)
  removeShortcuts()
