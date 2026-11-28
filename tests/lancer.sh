#!/bin/sh
# Essais hors Android : compile ServeurFtp, ServeurWeb, ClientFtp et lance EssaiTransfert.
set -e
# noms de fichiers accentués : le système de fichiers doit être lu en UTF-8
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ici=$(cd "$(dirname "$0")" && pwd)
sortie=$(mktemp -d)
javac -encoding UTF-8 -d "$sortie" \
  "$ici/../java/fr/utillage/transfert/ServeurFtp.java" \
  "$ici/../java/fr/utillage/transfert/ServeurWeb.java" \
  "$ici/../java/fr/utillage/transfert/ClientFtp.java" \
  "$ici/EssaiTransfert.java"
java -Dfile.encoding=UTF-8 -cp "$sortie" EssaiTransfert
