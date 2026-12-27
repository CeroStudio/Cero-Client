## Zip files, with the miniz of the launcher.

import std/[os, strutils]

const root = currentSourcePath().parentDir.parentDir.parentDir.parentDir
{.compile: root / "src" / "vendor" / "miniz.c".}

const header = root / "include" / "vendor" / "miniz.h"

type Zip {.importc: "mz_zip_archive", header: header.} = object

proc init(zip: ptr Zip, path: cstring, flags: uint32): cint {.importc: "mz_zip_reader_init_file", header: header.}
proc finish(zip: ptr Zip): cint {.importc: "mz_zip_reader_end", header: header.}
proc count(zip: ptr Zip): cuint {.importc: "mz_zip_reader_get_num_files", header: header.}
proc isFolder(zip: ptr Zip, i: cuint): cint {.importc: "mz_zip_reader_is_file_a_directory", header: header.}
proc name(zip: ptr Zip, i: cuint, buffer: cstring, size: cuint): cuint {.importc: "mz_zip_reader_get_filename", header: header.}
proc extract(zip: ptr Zip, i: cuint, path: cstring, flags: cuint): cint {.importc: "mz_zip_reader_extract_to_file", header: header.}

proc extractZip*(path, dest: string): seq[string] =
  ## Our archives have no folders. Returns the names of the files.
  var zip: Zip
  zeroMem(addr zip, sizeof(zip))
  if init(addr zip, path.cstring, 0) == 0:
    raise newException(IOError, path)
  defer: discard finish(addr zip)
  for i in 0.cuint ..< count(addr zip):
    if isFolder(addr zip, i) != 0:
      continue
    var buffer: array[512, char]
    discard name(addr zip, i, cast[cstring](addr buffer), buffer.len.cuint)
    var file = $cast[cstring](addr buffer)
    file.removePrefix("./")
    if file.len == 0 or file == ".." or '/' in file or '\\' in file:
      raise newException(IOError, path & ": " & file)
    if extract(addr zip, i, (dest / file).cstring, 0) == 0:
      raise newException(IOError, dest / file)
    result.add(file)
