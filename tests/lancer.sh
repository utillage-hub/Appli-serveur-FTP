#!/bin/sh
# Essais hors Android : FTP + page web (EssaiTransfert), puis LocalSend (EssaiLocalSend).
set -e
# noms de fichiers accentués : le système de fichiers doit être lu en UTF-8
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ici=$(cd "$(dirname "$0")" && pwd)
src="$ici/../java/fr/utillage/transfert"
sortie=$(mktemp -d)
javac -encoding UTF-8 -nowarn -d "$sortie" \
  "$src/ServeurFtp.java" "$src/ServeurWeb.java" "$src/ClientFtp.java" \
  "$src/Json.java" "$src/IdentiteTls.java" "$src/LocalSend.java" \
  "$ici/EssaiTransfert.java" "$ici/EssaiLocalSend.java" 2>&1 | grep -v "^Note:" || true
echo "== FTP et page web"
java -Dfile.encoding=UTF-8 -cp "$sortie" EssaiTransfert
echo "== LocalSend"
java -Dfile.encoding=UTF-8 -cp "$sortie" EssaiLocalSend
