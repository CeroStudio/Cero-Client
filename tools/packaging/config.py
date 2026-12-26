import re

LAUNCHER_VERSION = "4.3.1"

ASSETS_ROOT = "assets"
OUT_DAT     = "bin/assets/assets.dat"

MAX_FILE_SIZE   =  64 * 1024 * 1024
MAX_BUNDLE_SIZE = 512 * 1024 * 1024

# What the launcher reads. The rest of the folder is for the installers and the README.
INCLUDED = ("agent/", "lang/", "ui/")

ALLOWED_EXTENSIONS = {".json", ".xml", ".svg", ".png", ".ttf", ".txt", ".jar"}

VERSION_TAG_REGEX = re.compile(r'<%\s*version\s*%>', re.IGNORECASE)
