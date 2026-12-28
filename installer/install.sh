#!/bin/sh
# Downloads the CeroClient installer for Linux, macOS or FreeBSD, checks it and opens it:
#   curl -fsSL https://raw.githubusercontent.com/CeroStudio/Cero-Client/main/installer/install.sh | sh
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
pt*)
    downloading="Baixando o instalador do CeroClient…"
    opening="O instalador está abrindo."
    root="Execute este comando sem sudo: o CeroClient é instalado para o seu usuário."
    system="O CeroClient não existe para este sistema:"
    tool="Falta um destes programas:"
    network="O download falhou:"
    damaged="O arquivo recebido está danificado. Tente de novo daqui a pouco."
    ;;
it*)
    downloading="Download dell'installer di CeroClient…"
    opening="L'installer si sta aprendo."
    root="Esegui questo comando senza sudo: CeroClient si installa per il tuo utente."
    system="CeroClient non esiste per questo sistema:"
    tool="Manca uno di questi programmi:"
    network="Download non riuscito:"
    damaged="Il file ricevuto è danneggiato. Riprova tra un momento."
    ;;
nl*)
    downloading="De installer van CeroClient wordt gedownload…"
    opening="De installer wordt geopend."
    root="Voer deze opdracht uit zonder sudo: CeroClient wordt voor jouw gebruiker geïnstalleerd."
    system="CeroClient bestaat niet voor dit systeem:"
    tool="Een van deze programma's ontbreekt:"
    network="Het downloaden is mislukt:"
    damaged="Het ontvangen bestand is beschadigd. Probeer het zo meteen opnieuw."
    ;;
pl*)
    downloading="Pobieranie instalatora CeroClient…"
    opening="Instalator się otwiera."
    root="Uruchom to polecenie bez sudo: CeroClient instaluje się dla Twojego użytkownika."
    system="CeroClient nie istnieje dla tego systemu:"
    tool="Brakuje jednego z tych programów:"
    network="Pobieranie nie powiodło się:"
    damaged="Otrzymany plik jest uszkodzony. Spróbuj ponownie za chwilę."
    ;;
ru*)
    downloading="Скачивание установщика CeroClient…"
    opening="Установщик открывается."
    root="Запустите эту команду без sudo: CeroClient устанавливается для вашего пользователя."
    system="CeroClient не существует для этой системы:"
    tool="Не хватает одной из этих программ:"
    network="Не удалось скачать:"
    damaged="Полученный файл повреждён. Попробуйте ещё раз чуть позже."
    ;;
uk*)
    downloading="Завантаження інсталятора CeroClient…"
    opening="Інсталятор відкривається."
    root="Запустіть цю команду без sudo: CeroClient встановлюється для вашого користувача."
    system="CeroClient не існує для цієї системи:"
    tool="Бракує однієї з цих програм:"
    network="Не вдалося завантажити:"
    damaged="Отриманий файл пошкоджено. Спробуйте ще раз трохи згодом."
    ;;
cs*)
    downloading="Stahování instalátoru CeroClient…"
    opening="Instalátor se otevírá."
    root="Spusťte tento příkaz bez sudo: CeroClient se instaluje pro vašeho uživatele."
    system="CeroClient pro tento systém neexistuje:"
    tool="Chybí jeden z těchto programů:"
    network="Stahování se nezdařilo:"
    damaged="Přijatý soubor je poškozený. Zkuste to za chvíli znovu."
    ;;
tr*)
    downloading="CeroClient kurulum programı indiriliyor…"
    opening="Kurulum programı açılıyor."
    root="Bu komutu sudo olmadan çalıştırın: CeroClient sizin kullanıcınız için kurulur."
    system="CeroClient bu sistem için mevcut değil:"
    tool="Şu programlardan biri eksik:"
    network="İndirme başarısız oldu:"
    damaged="Alınan dosya hasarlı. Birazdan yeniden deneyin."
    ;;
ro*)
    downloading="Se descarcă programul de instalare CeroClient…"
    opening="Programul de instalare se deschide."
    root="Rulează această comandă fără sudo: CeroClient se instalează pentru utilizatorul tău."
    system="CeroClient nu există pentru acest sistem:"
    tool="Lipsește unul dintre aceste programe:"
    network="Descărcarea a eșuat:"
    damaged="Fișierul primit este deteriorat. Încearcă din nou peste puțin timp."
    ;;
hu*)
    downloading="A CeroClient telepítőjének letöltése…"
    opening="A telepítő megnyílik."
    root="Futtassa ezt a parancsot sudo nélkül: a CeroClient az Ön felhasználójának települ."
    system="A CeroClient nem létezik ehhez a rendszerhez:"
    tool="Ezen programok egyike hiányzik:"
    network="A letöltés nem sikerült:"
    damaged="A kapott fájl sérült. Próbálja újra egy pillanat múlva."
    ;;
sv*)
    downloading="Laddar ner CeroClients installationsprogram…"
    opening="Installationsprogrammet öppnas."
    root="Kör det här kommandot utan sudo: CeroClient installeras för din användare."
    system="CeroClient finns inte för det här systemet:"
    tool="Ett av dessa program saknas:"
    network="Nedladdningen misslyckades:"
    damaged="Den mottagna filen är skadad. Försök igen om en stund."
    ;;
id*)
    downloading="Mengunduh penginstal CeroClient…"
    opening="Penginstal sedang dibuka."
    root="Jalankan perintah ini tanpa sudo: CeroClient diinstal untuk pengguna Anda."
    system="CeroClient tidak tersedia untuk sistem ini:"
    tool="Salah satu program ini tidak ada:"
    network="Unduhan gagal:"
    damaged="File yang diterima rusak. Coba lagi sebentar lagi."
    ;;
ja*)
    downloading="CeroClient のインストーラーをダウンロードしています…"
    opening="インストーラーを開いています。"
    root="このコマンドは sudo なしで実行してください。CeroClient は現在のユーザーにインストールされます。"
    system="CeroClient はこのシステムに対応していません:"
    tool="次のプログラムのいずれかが必要です:"
    network="ダウンロードに失敗しました:"
    damaged="受信したファイルが破損しています。しばらくしてからもう一度お試しください。"
    ;;
ko*)
    downloading="CeroClient 설치 프로그램을 다운로드하는 중…"
    opening="설치 프로그램을 여는 중입니다."
    root="이 명령은 sudo 없이 실행하세요. CeroClient는 현재 사용자에게 설치됩니다."
    system="CeroClient는 이 시스템을 지원하지 않습니다:"
    tool="다음 프로그램 중 하나가 필요합니다:"
    network="다운로드하지 못했습니다:"
    damaged="받은 파일이 손상되었습니다. 잠시 후 다시 시도하세요."
    ;;
zh*)
    downloading="正在下载 CeroClient 安装程序…"
    opening="正在打开安装程序。"
    root="请不要使用 sudo 运行此命令：CeroClient 会安装到您的用户下。"
    system="CeroClient 不支持此系统:"
    tool="缺少以下程序之一:"
    network="下载失败:"
    damaged="收到的文件已损坏。请稍后重试。"
    ;;
vi*)
    downloading="Đang tải trình cài đặt CeroClient…"
    opening="Trình cài đặt đang mở."
    root="Chạy lệnh này không dùng sudo: CeroClient được cài đặt cho người dùng của bạn."
    system="CeroClient không có cho hệ thống này:"
    tool="Thiếu một trong các chương trình này:"
    network="Tải xuống thất bại:"
    damaged="Tệp nhận được bị hỏng. Hãy thử lại sau giây lát."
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
    # Not released for now: see build-macos in .github/workflows/release.yml.
    # Darwin-arm64) target=macos-arm64 ;;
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
