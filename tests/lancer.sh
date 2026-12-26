#!/bin/sh
# Essais hors Android : FTP + page web (EssaiTransfert), LocalSend (EssaiLocalSend),
# puis sauvegarde NAS (EssaiSauvegarde : chiffrement toujours, partage SMB réel si impacket est là).
set -e
# noms de fichiers accentués : le système de fichiers doit être lu en UTF-8
export LC_ALL=C.UTF-8 LANG=C.UTF-8
ici=$(cd "$(dirname "$0")" && pwd)
python3 "$ici/../outils/construire.py" >/dev/null
src="$ici/../java/fr/utillage/transfert"
sortie=$(mktemp -d)
javac -encoding UTF-8 -nowarn -d "$sortie" \
  "$src/ServeurFtp.java" "$src/ServeurWeb.java" "$src/ClientFtp.java" \
  "$src/Acces.java" "$src/Boite.java" "$src/Reseau.java" "$src/PagePartage.java" \
  "$src/Json.java" "$src/Historique.java" "$src/Apercu.java" "$src/IdentiteTls.java" "$src/LocalSend.java" \
  "$ici/EssaiTransfert.java" "$ici/EssaiLocalSend.java" "$ici/ApercuEssai.java" 2>&1 | grep -v "^Note:" || true
echo "== FTP"
java -Dfile.encoding=UTF-8 -cp "$sortie" EssaiTransfert
echo "== Page de partage : accès, chiffrement, attaques"
python3 "$ici/securite.py" "$sortie"
echo "== LocalSend"
java -Dfile.encoding=UTF-8 -cp "$sortie" EssaiLocalSend
echo "== Sauvegarde sur un NAS"
# smbj et ses dépendances (Maven Central), gardés dans tests/lib/ (ignoré par git)
lib="$ici/lib"; mkdir -p "$lib"
for j in com/hierynomus/smbj/0.13.0/smbj-0.13.0.jar com/hierynomus/asn-one/0.6.0/asn-one-0.6.0.jar \
         org/bouncycastle/bcprov-jdk18on/1.78.1/bcprov-jdk18on-1.78.1.jar org/slf4j/slf4j-api/2.0.13/slf4j-api-2.0.13.jar \
         net/engio/mbassador/1.3.0/mbassador-1.3.0.jar; do
  f="$lib/$(basename "$j")"
  [ -s "$f" ] || curl -fsSL -o "$f" "https://repo1.maven.org/maven2/$j"
done
cp=$(ls "$lib"/*.jar | tr '\n' ':')
javac -encoding UTF-8 -nowarn -cp "$cp" -d "$sortie" "$src/SauvegardeReseau.java" "$ici/EssaiSauvegarde.java" 2>&1 | grep -v "^Note:" || true
(cd "$sortie" && java -Dfile.encoding=UTF-8 -cp "$sortie:$cp" EssaiSauvegarde 2>&1 | grep -v "^SLF4J")
