## Installs and removes CeroClient, for the current user only. The bootstrapper downloads the launcher itself.

import std/[httpclient, json, os, osproc, streams, strutils]
import archive

const
  releases {.strdefine.} = "https://github.com/CeroStudio/Cero-Client/releases/latest/download"
  system = when defined(linux): "linux" elif defined(freebsd): "freebsd" else: ""
  processor = when defined(amd64): "x86_64" elif defined(arm64): "arm64" else: ""
  supported* = system != "" and processor != ""
  package = "CeroClient-bootstrapper-" & system & "-" & processor & ".zip"
  bootstrapper = "ceroclient-bootstrapper"
  icon = staticRead("../assets/logo.png")
  languages* = {
    "de-de": staticRead("../assets/lang/de-de.json"),
    "en-us": staticRead("../assets/lang/en-us.json"),
    "es-es": staticRead("../assets/lang/es-es.json"),
    "fr-fr": staticRead("../assets/lang/fr-fr.json")}

type
  NetworkError* = object of CatchableError
  DamagedError* = object of CatchableError
  ClosedError* = object of CatchableError
  Progress* = proc (part: float) {.gcsafe.}  ## Raises ClosedError to stop.

proc folder*(): string = getHomeDir() / ".ceroclient"

proc dataHome(): string =
  result = getEnv("XDG_DATA_HOME")
  if not result.isAbsolute:
    result = getHomeDir() / ".local" / "share"

proc menuFile(): string = dataHome() / "applications" / "ceroclient.desktop"
proc iconFile(): string = dataHome() / "icons" / "hicolor" / "256x256" / "apps" / "ceroclient.png"
proc linkFile(): string = getHomeDir() / ".local" / "bin" / "ceroclient"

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
  for output in [run("sha256sum", path), run("sha256", "-q", path)]:
    if output.len > 0:
      # sha256sum starts the line with "\" when the path has special characters.
      return output.splitWhitespace()[0].strip(chars = {'\\'}).toLowerAscii()
  raise newException(OSError, "sha256sum")

proc download(name: string, progress: Progress): string =
  let client = newHttpClient(userAgent = "CeroClient-Installer", timeout = 20_000)
  defer: client.close()
  client.onProgressChanged = proc (total, done, speed: BiggestInt) {.closure, gcsafe.} =
    progress(if total > 0: done.float / total.float else: 0.0)
  try:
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
  setFilePermissions(fresh / bootstrapper, {fpUserRead, fpUserWrite, fpUserExec, fpGroupRead, fpGroupExec, fpOthersRead, fpOthersExec})
  for file in files:
    # Even if the previous one is running.
    moveFile(fresh / file, folder() / file)
  # So that the bootstrapper knows that it is up to date.
  writeFile(folder() / package & ".sha256", hash)

  addToMenu()
  try:
    createDir(linkFile().parentDir)
    removeLink()
    if not fileExists(linkFile()) and not symlinkExists(linkFile()):
      createSymlink(folder() / bootstrapper, linkFile())
  except OSError:
    discard  # Only useful in a terminal.
  refreshMenu()

proc start*() =
  startProcess(folder() / bootstrapper, workingDir = folder(), options = {poDaemon, poParentStreams}).close()

proc uninstall*() =
  ## The accounts, the settings and the instances stay.
  for name in [bootstrapper, "CeroClient", "libhusk.so", "assets.dat", "LICENSE", "THIRD_PARTY_LICENSES.txt", "ceroclient.ico"]:
    removeFile(folder() / name)
  for pattern in ["CeroClient-*.zip", "CeroClient-*.zip.sha256"]:
    for path in walkFiles(folder() / pattern):
      removeFile(path)
  removeFile(menuFile())
  removeFile(iconFile())
  removeLink()
  refreshMenu()
