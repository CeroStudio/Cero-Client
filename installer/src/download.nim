## Downloads with the curl of the system: macOS has it, but not the OpenSSL that Nim wants.

{.passL: "-lcurl".}

type
  Curl {.importc: "CURL", header: "<curl/curl.h>", incompleteStruct.} = object
  Transfer = object
    content: string
    moved: proc (part: float) {.gcsafe.}
    stopped: ref CatchableError

{.push header: "<curl/curl.h>".}
proc curl_easy_init(): ptr Curl {.importc.}
proc curl_easy_cleanup(curl: ptr Curl) {.importc.}
proc curl_easy_perform(curl: ptr Curl): cint {.importc.}
proc curl_easy_setopt(curl: ptr Curl, option: cint): cint {.importc, varargs, discardable.}
var
  CURLOPT_URL {.importc.}: cint
  CURLOPT_USERAGENT {.importc.}: cint
  CURLOPT_FOLLOWLOCATION {.importc.}: cint
  CURLOPT_FAILONERROR {.importc.}: cint
  CURLOPT_NOSIGNAL {.importc.}: cint
  CURLOPT_CONNECTTIMEOUT {.importc.}: cint
  CURLOPT_LOW_SPEED_LIMIT {.importc.}: cint
  CURLOPT_LOW_SPEED_TIME {.importc.}: cint
  CURLOPT_ERRORBUFFER {.importc.}: cint
  CURLOPT_WRITEFUNCTION {.importc.}: cint
  CURLOPT_WRITEDATA {.importc.}: cint
  CURLOPT_NOPROGRESS {.importc.}: cint
  CURLOPT_XFERINFOFUNCTION {.importc.}: cint
  CURLOPT_XFERINFODATA {.importc.}: cint
{.pop.}

proc receive(data: pointer, size, count: csize_t, transfer: ptr Transfer): csize_t {.cdecl.} =
  let length = int(size * count)
  if length > 0:
    let start = transfer.content.len
    transfer.content.setLen(start + length)
    copyMem(addr transfer.content[start], data, length)
  csize_t(length)

proc advance(transfer: ptr Transfer, total, done, sending, sent: int64): cint {.cdecl.} =
  # An exception cannot go through curl.
  try:
    transfer.moved(if total > 0: done.float / total.float else: 0.0)
  except CatchableError as e:
    transfer.stopped = e
    return 1

proc fetch*(address, agent: string, moved: proc (part: float) {.gcsafe.}): string =
  ## Raises IOError, or what `moved` raises to stop.
  let curl = curl_easy_init()
  if curl == nil:
    raise newException(IOError, "curl")
  defer: curl_easy_cleanup(curl)
  var
    transfer = Transfer(moved: moved)
    problem: array[256, char]
  curl_easy_setopt(curl, CURLOPT_URL, address.cstring)
  curl_easy_setopt(curl, CURLOPT_USERAGENT, agent.cstring)
  curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, clong(1))
  curl_easy_setopt(curl, CURLOPT_FAILONERROR, clong(1))
  curl_easy_setopt(curl, CURLOPT_NOSIGNAL, clong(1))
  curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT, clong(20))
  curl_easy_setopt(curl, CURLOPT_LOW_SPEED_LIMIT, clong(1))
  curl_easy_setopt(curl, CURLOPT_LOW_SPEED_TIME, clong(20))
  curl_easy_setopt(curl, CURLOPT_ERRORBUFFER, cast[pointer](addr problem))
  curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, receive)
  curl_easy_setopt(curl, CURLOPT_WRITEDATA, addr transfer)
  curl_easy_setopt(curl, CURLOPT_NOPROGRESS, clong(0))
  curl_easy_setopt(curl, CURLOPT_XFERINFOFUNCTION, advance)
  curl_easy_setopt(curl, CURLOPT_XFERINFODATA, addr transfer)
  let code = curl_easy_perform(curl)
  if transfer.stopped != nil:
    raise transfer.stopped
  if code != 0:
    raise newException(IOError, "curl " & $code & " " & $cast[cstring](addr problem))
  transfer.content
