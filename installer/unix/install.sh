#!/bin/sh
# Downloads the CeroClient installer for Linux, macOS or FreeBSD, checks it and opens it:
#   curl -fsSL https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/unix/install.sh | sh
# Without curl: wget -qO- ADDRESS | sh, or on FreeBSD: fetch -qo - ADDRESS | sh
set -eu

releases=${CERO_RELEASES:-https://github.com/CeroStudio/Cero-Client/releases/latest/download}

case "${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}" in
fr*)
    downloading="Téléchargement de l'installeur de CeroClient…"
    opening="L'installeur s'ouvre."
    root="Lancez cette commande sans sudo : CeroClient s'installe pour votre session."
    system="CeroClient n'existe pas pour ce système :"
    tool="Il manque un de ces programmes :"
    network="Le téléchargement a échoué :"
    damaged="Le fichier reçu est abîmé. Réessayez dans un instant."
    ;;
de*)
    downloading="Das Installationsprogramm von CeroClient wird heruntergeladen…"
    opening="Das Installationsprogramm wird geöffnet."
    root="Starten Sie diesen Befehl ohne sudo: CeroClient wird für Ihren Benutzer installiert."
    system="CeroClient gibt es für dieses System nicht:"
    tool="Eines dieser Programme fehlt:"
    network="Der Download ist fehlgeschlagen:"
    damaged="Die empfangene Datei ist beschädigt. Versuchen Sie es gleich noch einmal."
    ;;
es*)
    downloading="Descargando el instalador de CeroClient…"
    opening="Se abre el instalador."
    root="Ejecute este comando sin sudo: CeroClient se instala para su usuario."
    system="CeroClient no existe para este sistema:"
    tool="Falta uno de estos programas:"
    network="La descarga ha fallado:"
    damaged="El archivo recibido está dañado. Inténtelo de nuevo en un momento."
    ;;
*)
    downloading="Downloading the CeroClient installer…"
    opening="The installer is opening."
    root="Run this command without sudo: CeroClient is installed for your user."
    system="CeroClient does not exist for this system:"
    tool="One of these programs is missing:"
    network="The download failed:"
    damaged="The file received is damaged. Try again in a moment."
    ;;
esac

fail() {
    echo "$*" >&2
    exit 1
}

has() {
    command -v "$1" >/dev/null 2>&1
}

download() {
    if has curl; then
        curl -fsSL --connect-timeout 10 -o "$2" "$1"
    elif has wget; then
        wget -qO "$2" "$1"
    elif has fetch; then
        fetch -qo "$2" "$1"
    else
        fail "$tool curl, wget, fetch"
    fi || fail "$network $1"
}

hash() {
    if has sha256sum; then
        sha256sum <"$1" | cut -d ' ' -f 1
    elif has sha256; then
        sha256 -q "$1"
    elif has shasum; then
        shasum -a 256 <"$1" | cut -d ' ' -f 1
    else
        fail "$tool sha256sum, sha256, shasum"
    fi
}

# In a function: a script cut in the middle of its download does nothing.
main() {
    [ "$(id -u)" -ne 0 ] || fail "$root"
    case "$(uname -s)-$(uname -m)" in
    Linux-x86_64) target=linux-x86_64 ;;
    Linux-aarch64 | Linux-arm64) target=linux-arm64 ;;
    FreeBSD-amd64) target=freebsd-x86_64 ;;
    Darwin-arm64) target=macos-arm64 ;;
    *) fail "$system $(uname -s) $(uname -m)" ;;
    esac

    archive=CeroClient-installer-$target.tar.gz
    folder=$(mktemp -d)
    trap 'rm -rf "$folder"' EXIT
    trap 'exit 1' HUP INT TERM

    echo "$downloading"
    download "$releases/checksums.txt" "$folder/checksums.txt"
    download "$releases/$archive" "$folder/$archive"
    wanted=$(awk -v name="$archive" '$2 == name || $2 == "*" name { print $1 }' "$folder/checksums.txt")
    found=$(hash "$folder/$archive")
    [ -n "$found" ] && [ "$found" = "$wanted" ] || fail "$damaged"

    tar -xzf "$folder/$archive" -C "$folder"
    echo "$opening"
    # The standard input is this script. The launcher, started at the end, has nothing to say in the terminal.
    "$folder/cero-installer" </dev/null >/dev/null
}

main
