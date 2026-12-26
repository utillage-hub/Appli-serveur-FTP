// Écran « Transfert de fichiers » : parcours en trois étapes, code QR, liste du dossier
// partagé, client FTP et vérification point par point.
// Dépend de : esc, el, store, parse, fmt, toast, clipCopy, haptic, qrSvg.
// Dépend du pont natif window.NB, décrit dans PONT.md.

function ftAnim(){
  return '<div class="ftanim"><svg viewBox="0 0 320 120" role="img" aria-label="Le téléphone ouvre un partage, l\'ordinateur s\'y connecte par le Wi-Fi, les fichiers circulent">'+
    // téléphone
    '<g class="fa-tel"><rect x="16" y="26" width="46" height="74" rx="7" fill="var(--chip)" stroke="var(--fg)" stroke-width="2"/>'+
    '<rect x="21" y="34" width="36" height="54" rx="2" fill="var(--card)"/>'+
    '<circle class="fa-led" cx="39" cy="94" r="3.2" fill="var(--muted)"/>'+
    '<rect class="fa-qr" x="27" y="42" width="22" height="22" fill="var(--fg)" opacity="0"/>'+
    '<rect class="fa-qr" x="30" y="45" width="6" height="6" fill="var(--card)" opacity="0"/>'+
    '<rect class="fa-qr" x="40" y="45" width="6" height="6" fill="var(--card)" opacity="0"/>'+
    '<rect class="fa-qr" x="30" y="55" width="6" height="6" fill="var(--card)" opacity="0"/></g>'+
    // ondes
    '<g class="fa-ondes" fill="none" stroke="var(--red)" stroke-width="2.4" stroke-linecap="round">'+
    '<path class="fa-o1" d="M78 63 a16 16 0 0 1 0 -22"/><path class="fa-o2" d="M90 70 a28 28 0 0 1 0 -36"/>'+
    '<path class="fa-o3" d="M102 77 a40 40 0 0 1 0 -50"/></g>'+
    // ordinateur
    '<g class="fa-pc"><rect x="196" y="28" width="92" height="58" rx="5" fill="var(--chip)" stroke="var(--fg)" stroke-width="2"/>'+
    '<rect x="202" y="34" width="80" height="44" rx="2" fill="var(--card)"/>'+
    '<path d="M182 100 h120 l-10 -14 h-100 z" fill="var(--chip)" stroke="var(--fg)" stroke-width="2" stroke-linejoin="round"/></g>'+
    // fichier qui voyage
    '<g class="fa-fic"><rect x="-9" y="-11" width="18" height="22" rx="2" fill="var(--card)" stroke="var(--red)" stroke-width="2"/>'+
    '<path d="M-5 -5 h10 M-5 0 h10 M-5 5 h6" stroke="var(--red)" stroke-width="1.6" stroke-linecap="round"/></g>'+
    '</svg><div class="ftpas3">'+
    '<span data-t="1"><b>1</b> Tu ouvres le partage</span>'+
    '<span data-t="2"><b>2</b> En face, on scanne ou on tape l\'adresse</span>'+
    '<span data-t="3"><b>3</b> Les fichiers passent</span></div></div>';
}

function ftUrl(etat){
  if(!etat||!etat.adresses||!etat.adresses.length) return '';
  return etat.portWeb ? 'http://'+etat.adresses[0]+':'+etat.portWeb
                      : 'ftp://'+etat.adresses[0]+':'+etat.port;
}

// Le pont peut être l'objet NB de l'hôte, ou PontTransfert du module exposé sous NBTransfert.
function ftPont(nom){ const L=[window.NB,window.NBTransfert];
  for(let k=0;k<L.length;k++){ const P=L[k]; if(P&&typeof P[nom]==='function') return P; } return null; }
function ftpAppel2(nom,a,b){ try{ const P=ftPont(nom); if(!P) return null; return P[nom](a,b); }catch(e){ return null; } }
function ftpAppel(nom,arg){ try{ const P=ftPont(nom); if(!P) return null;
  return arg===undefined?P[nom]():P[nom](arg); }catch(e){ return null; } }
function ftpJson(nom,arg){ const r=ftpAppel(nom,arg); if(r==null) return null;
  try{ return JSON.parse(r); }catch(e){ return null; } }
const octets=o=>{ o=+o; if(!isFinite(o)||o<0) return '—';
  if(o<1024) return o+' o'; if(o<1048576) return fmt(o/1024,1)+' ko';
  if(o<1073741824) return fmt(o/1048576,1)+' Mo'; return fmt(o/1073741824,2)+' Go'; };
const FT_DEF={port:2121,utilisateur:'caisse',motDePasse:'',ecriture:true,localsend:true,alias:'',pin:'',accordAuto:false,ftp:false,tls:false,renforce:false,accord:false,minutes:15,reseau:'wifi',internet:false,apNom:'',apMdp:''};
function ftReglages(){ let r={}; try{ r=JSON.parse(store('ftCfg')||'{}')||{}; }catch(e){ r={}; }
  if(r.motDePasse==='outils') r.motDePasse='';   // l'ancien mot de passe d'origine, le même partout : on n'en veut plus
  return Object.assign({},FT_DEF,r); }
function ftGarde(o){ const c=Object.assign(ftReglages(),o); store('ftCfg',JSON.stringify(c)); return c; }
function ftClient(){ let r={}; try{ r=JSON.parse(store('ftCli')||'{}')||{}; }catch(e){ r={}; }
  return Object.assign({hote:'',port:21,utilisateur:'',motDePasse:'',chemin:''},r); }

// ---------- Base documentaire informatique ----------
// Paires du RJ45 dans l'ordre des broches, pour les deux codes de couleur.
const RJ_B=[['1','Blanc-orange','#f0f0ee','#e8762c'],['2','Orange','#e8762c',''],['3','Blanc-vert','#f0f0ee','#3a9a4e'],
 ['4','Bleu','#2f6fd0',''],['5','Blanc-bleu','#f0f0ee','#2f6fd0'],['6','Vert','#3a9a4e',''],
 ['7','Blanc-marron','#f0f0ee','#8a5a32'],['8','Marron','#8a5a32','']];
const RJ_A=[['1','Blanc-vert','#f0f0ee','#3a9a4e'],['2','Vert','#3a9a4e',''],['3','Blanc-orange','#f0f0ee','#e8762c'],
 ['4','Bleu','#2f6fd0',''],['5','Blanc-bleu','#f0f0ee','#2f6fd0'],['6','Orange','#e8762c',''],
 ['7','Blanc-marron','#f0f0ee','#8a5a32'],['8','Marron','#8a5a32','']];

const RJ_CAT=[
 ['Cat 5e','100 MHz','1 Gbit/s sur 100 m','Le minimum encore acceptable. Tient 2,5 Gbit/s sur une courte longueur.'],
 ['Cat 6','250 MHz','1 Gbit/s sur 100 m · 10 Gbit/s sur 37 à 55 m','Le bon rapport prix/performance pour une maison ou un atelier.'],
 ['Cat 6A','500 MHz','10 Gbit/s sur 100 m','Plus gros et plus raide : prévois des chemins de câbles et des rayons de courbure larges.'],
 ['Cat 7 / 7A','600 à 1 000 MHz','10 Gbit/s sur 100 m','Normalisée avec les connecteurs GG45 ou TERA, pas avec le RJ45 : en pratique on reste en 6A.'],
 ['Cat 8','2 000 MHz','25 à 40 Gbit/s sur 30 m','Pour relier deux baies de serveurs, pas pour câbler un bâtiment.']];
const RJ_BLIND=[
 ['U/UTP','Aucun blindage','Chez soi, en l\'absence de perturbation. Le moins cher, le plus souple.'],
 ['F/UTP','Feuillard autour des 4 paires','Le standard en entreprise : bonne tenue aux parasites, mise à la terre nécessaire.'],
 ['U/FTP','Feuillard autour de chaque paire','Limite la diaphonie : utile en Cat 6A et au-dessus.'],
 ['S/FTP','Tresse générale + feuillard par paire','Atelier, local technique, proximité de variateurs et de machines à souder.']];
const RJ_POE=[
 ['802.3af (PoE)','15,4 W au port, 12,95 W utiles','Téléphone IP, point d\'accès simple, caméra fixe.'],
 ['802.3at (PoE+)','30 W au port, 25,5 W utiles','Caméra motorisée, point d\'accès Wi-Fi 6, petit écran.'],
 ['802.3bt type 3','60 W au port, 51 W utiles','Caméra chauffante, borne, écran d\'affichage.'],
 ['802.3bt type 4','90 W au port, 71 W utiles','Éclairage LED piloté, client léger, borne de recharge de vélo.']];
const RJ_ERR=[
 ['Paires détorsadées trop loin','La torsade annule les parasites : au-delà de 13 mm détorsadés, la diaphonie grimpe et le lien tombe à 100 Mbit/s.'],
 ['Câble souple en prise murale','Le multibrin ne tient pas dans un connecteur à déplacement d\'isolant. Monobrin pour le fixe, multibrin pour les cordons.'],
 ['Rayon de courbure trop serré','Au minimum 4 fois le diamètre du câble en pose, 8 fois en traction. Une agrafe trop serrée suffit à écraser une paire.'],
 ['Longé le long du 230 V','Garde 20 à 30 cm d\'écart, ou croise à 90°. Dans la même goulotte, il faut une cloison.'],
 ['Plus de 100 m','90 m de câble fixe + 2 × 5 m de cordons. Au-delà, il faut un commutateur intermédiaire, pas une rallonge.'],
 ['Pas de test','Un testeur de continuité ne vérifie que l\'ordre des fils. Pour un lien certifié il faut un testeur de performance.']];

const FIB_TYPES=[
 ['OS1 / OS2 monomode','9 / 125 µm','Jaune','Des dizaines de kilomètres, à 1310 et 1550 nm. OS2 pour l\'extérieur et les longues liaisons.'],
 ['OM1 multimode','62,5 / 125 µm','Orange','Ancien. 1 Gbit/s sur 275 m, 10 Gbit/s sur 33 m.'],
 ['OM2 multimode','50 / 125 µm','Orange','1 Gbit/s sur 550 m, 10 Gbit/s sur 82 m.'],
 ['OM3 optimisé laser','50 / 125 µm','Turquoise','10 Gbit/s sur 300 m, à 850 nm. Le minimum dans une baie récente.'],
 ['OM4 optimisé laser','50 / 125 µm','Turquoise ou violet','10 Gbit/s sur 400 à 550 m, 100 Gbit/s sur 150 m.'],
 ['OM5 large bande','50 / 125 µm','Vert lime','Plusieurs longueurs d\'onde de 850 à 950 nm sur une seule fibre.']];
const FIB_CONN=[
 ['LC','Petit, à clip, en duplex','Le connecteur des baies et des modules SFP : deux fois plus dense que le SC.'],
 ['SC','Carré, push-pull','Très répandu sur les boîtiers d\'arrivée fibre des opérateurs.'],
 ['ST','Baïonnette ronde','Ancien, encore présent sur les réseaux industriels multimode.'],
 ['FC','Vissé','Mesure et laboratoire : il ne bouge pas, même avec des vibrations.'],
 ['MPO / MTP','12 à 24 fibres dans un seul corps','Liens 40 et 100 Gbit/s entre baies.']];
const FIB_PERTE=[
 ['Fibre monomode à 1310 nm','0,35 dB par km'],
 ['Fibre monomode à 1550 nm','0,22 dB par km'],
 ['Fibre multimode à 850 nm','environ 3 dB par km'],
 ['Soudure par fusion','0,05 à 0,1 dB'],
 ['Connecteur (paire de férules)','0,3 à 0,5 dB'],
 ['Connecteur mécanique sur site','0,2 à 0,5 dB, et il vieillit moins bien qu\'une soudure']];
const FIB_REG=[
 ['Ne jamais regarder dans une fibre','L\'infrarouge ne se voit pas et la pupille ne se ferme pas. On contrôle avec une caméra ou un détecteur, jamais à l\'œil.'],
 ['Nettoyer avant chaque connexion','Une poussière sur une férule de 9 µm suffit à couper la liaison. Stylo nettoyeur ou lingette non pelucheuse, à chaque branchement.'],
 ['Rayon de courbure','30 mm au minimum sur une fibre classique, 10 à 15 mm sur une G.657 dite insensible aux courbures. Un coude trop serré fuit de la lumière.'],
 ['APC ou UPC, pas les deux','Vert (APC, poli à 8°) et bleu (UPC, poli droit) ne se mélangent pas : les relier abîme les férules et renvoie le signal.'],
 ['Budget optique','Puissance d\'émission − sensibilité du récepteur = marge disponible. On enlève les pertes de la fibre, des soudures et des connecteurs, et on garde 3 dB de réserve.']];

const WIFI_NORMES=[
 ['802.11b (1999)','2,4 GHz','11 Mbit/s','Historique. Ralentit tout le réseau s\'il reste un appareil en b.'],
 ['802.11g (2003)','2,4 GHz','54 Mbit/s','Encore présent sur de vieux automates.'],
 ['Wi-Fi 4 — 802.11n (2009)','2,4 et 5 GHz','600 Mbit/s','Première norme à plusieurs antennes (MIMO).'],
 ['Wi-Fi 5 — 802.11ac (2013)','5 GHz','3,5 Gbit/s','Canaux larges de 80 et 160 MHz.'],
 ['Wi-Fi 6 — 802.11ax (2019)','2,4 et 5 GHz','9,6 Gbit/s','Gère la foule : OFDMA, meilleure autonomie des objets connectés.'],
 ['Wi-Fi 6E (2021)','ajoute 6 GHz','9,6 Gbit/s','Bande neuve, vide, mais qui traverse mal les murs.'],
 ['Wi-Fi 7 — 802.11be (2024)','2,4, 5 et 6 GHz','46 Gbit/s','Canaux de 320 MHz, et un appareil peut utiliser deux bandes à la fois.']];
const WIFI_BANDES=[
 ['2,4 GHz','13 canaux en Europe, 3 seulement sans recouvrement : 1, 6 et 11','Traverse les murs, porte loin, mais saturée (Bluetooth, micro-ondes, caméras).'],
 ['5 GHz','19 canaux de 20 MHz, dont une partie sous DFS','Le bon choix par défaut : rapide et moins encombrée. Le DFS impose de libérer le canal si un radar est détecté.'],
 ['6 GHz','24 canaux de 20 MHz, bande récente','Vide, donc rapide, mais très atténuée par les murs : une borne par pièce.']];
const WIFI_REG=[
 ['Puissance autorisée en Europe','100 mW (20 dBm) PIRE en 2,4 GHz · 200 mW en intérieur sur 5 150 à 5 350 MHz · 1 W sur 5 470 à 5 725 MHz avec DFS et TPC.'],
 ['Canaux 2,4 GHz','Ne prends que 1, 6 ou 11, et reste en 20 MHz. Un canal de 40 MHz en 2,4 GHz gêne tous les voisins et n\'apporte rien.'],
 ['Débit réel','Compte 40 à 60 % du débit annoncé, partagé entre tous les appareils connectés à la borne.'],
 ['Sécurité','WPA2-AES au minimum, WPA3 si tous les appareils suivent. WEP et WPS sont à désactiver : ils se cassent en quelques minutes.'],
 ['Plusieurs bornes','Même nom de réseau (SSID), même mot de passe, canaux différents, et au moins 15 % de recouvrement pour que le passage d\'une borne à l\'autre soit propre.'],
 ['Atelier métallique','Une cloison métallique arrête le 5 GHz. Mieux vaut plusieurs petites bornes qu\'une grosse, et du câble pour les relier.']];

const IP_PRIV=[
 ['10.0.0.0/8','10.0.0.0 à 10.255.255.255','16 777 214 adresses. Grandes entreprises, réseaux industriels.'],
 ['172.16.0.0/12','172.16.0.0 à 172.31.255.255','1 048 574 adresses. Souvent utilisée par Docker.'],
 ['192.168.0.0/16','192.168.0.0 à 192.168.255.255','65 534 adresses. Les box et les petits réseaux.'],
 ['169.254.0.0/16','169.254.0.0 à 169.254.255.255','APIPA : l\'appareil s\'est attribué une adresse tout seul, faute de DHCP. C\'est un symptôme, pas un réglage.']];
const IP_PORTS=[
 ['20 / 21','FTP','Transfert de fichiers. 21 pour les commandes, 20 ou un port haut pour les données.'],
 ['22','SSH / SFTP','Console à distance et transfert chiffré.'],
 ['53','DNS','Traduit les noms en adresses. S\'il tombe, « plus d\'Internet » alors que le ping passe.'],
 ['67 / 68','DHCP','Distribution automatique des adresses.'],
 ['80 / 443','HTTP / HTTPS','Web. 443 est chiffré.'],
 ['123','NTP','Heure réseau. Une heure fausse casse les certificats.'],
 ['445','SMB','Partage de fichiers Windows.'],
 ['502','Modbus TCP','Automates et supervision industrielle.'],
 ['1883 / 8883','MQTT','Objets connectés. 8883 est chiffré.'],
 ['3389','RDP','Bureau à distance Windows.']];
const IP_DEP=[
 ['1. Le lien physique','La LED du port est-elle allumée des deux côtés ? Pas de LED = câble, prise ou port. Change de cordon avant de chercher plus loin.'],
 ['2. L\'adresse','<code>ipconfig</code> sous Windows, <code>ip a</code> sous Linux. Une adresse en 169.254.x.x veut dire que le DHCP n\'a pas répondu.'],
 ['3. La passerelle','<code>ping</code> de l\'adresse de la box ou du routeur. Si ça ne passe pas, le problème est dans le réseau local.'],
 ['4. L\'extérieur','<code>ping 1.1.1.1</code>. Ça passe ? Alors le routage va jusqu\'à Internet.'],
 ['5. Les noms','<code>ping www.example.com</code>. L\'adresse passe mais pas le nom : c\'est le DNS.'],
 ['6. Le chemin','<code>tracert</code> ou <code>traceroute</code> montre où ça s\'arrête. <code>nslookup</code> interroge directement un serveur DNS.']];

// Brochage d'un connecteur RJ45 : la fiche vue de face, clip en dessous, broche 1 à gauche.
function rjSVG(code){
  const L=code==='A'?RJ_A:RJ_B, W=300, H=86, bx=46, by=10, bw=214, bh=50, pas=bw/8;
  let fils='';
  L.forEach(function(f,i){
    const x=bx+pas*i+2.2, w=pas-4.4;
    fils+=`<rect x="${x.toFixed(1)}" y="${by+7}" width="${w.toFixed(1)}" height="${bh-14}" fill="${f[2]}" stroke="#2a2522" stroke-width=".7" rx="1.5"/>`;
    if(f[3]) fils+=`<rect x="${x.toFixed(1)}" y="${(by+7+(bh-14)*0.26).toFixed(1)}" width="${w.toFixed(1)}" height="${((bh-14)*0.16).toFixed(1)}" fill="${f[3]}"/>`
                 + `<rect x="${x.toFixed(1)}" y="${(by+7+(bh-14)*0.58).toFixed(1)}" width="${w.toFixed(1)}" height="${((bh-14)*0.16).toFixed(1)}" fill="${f[3]}"/>`;
    fils+=`<text x="${(x+w/2).toFixed(1)}" y="${by+bh+14}" text-anchor="middle" class="rjnum">${f[0]}</text>`;
  });
  return `<svg viewBox="0 0 ${W} ${H}" class="rjsvg" role="img" aria-label="Brochage T568${code}, broche 1 à gauche">`
    + `<rect x="${bx-4}" y="${by}" width="${bw+8}" height="${bh}" rx="3" class="rjbody"/>`
    + `<path d="M${bx+bw*0.38} ${by+bh} h${(bw*0.24).toFixed(1)} v8 h-${(bw*0.24).toFixed(1)} z" class="rjclip"/>`
    + fils
    + `<text x="${bx-10}" y="${by+bh/2}" text-anchor="end" dominant-baseline="middle" class="rjcode">T568${code}</text></svg>`;
}
// Le même brochage en toutes lettres : c'est ce qu'on lit en sertissant.
function rjTable(){
  const pastille=f=>`<span class="rjp" style="background:${f[2]}">`+(f[3]?`<i style="background:${f[3]}"></i>`:'')+`</span>`;
  return '<div class="tbl nettbl rjtbl"><table><thead><tr><th>Broche</th><th>T568B</th><th>T568A</th></tr></thead><tbody>'
    + RJ_B.map(function(f,i){ const a=RJ_A[i];
        return '<tr><td class="rjb">'+f[0]+'</td><td>'+pastille(f)+esc(f[1])+'</td><td>'+pastille(a)+esc(a[1])+'</td></tr>'; }).join('')
    + '</tbody></table></div>';
}
// Les trois canaux qui ne se recouvrent pas en 2,4 GHz
function wifiCanaux(){
  const W=330,H=78,x0=26,x1=316,y=46;
  let g='';
  for(let c=1;c<=13;c++){ const x=x0+(x1-x0)*(c-1)/12;
    const fort=(c===1||c===6||c===11);
    g+=`<line x1="${x.toFixed(1)}" y1="${y}" x2="${x.toFixed(1)}" y2="${y+6}" class="wfk${fort?' on':''}"/>`
     + `<text x="${x.toFixed(1)}" y="${y+17}" text-anchor="middle" class="wfn${fort?' on':''}">${c}</text>`;
    if(fort){ const l=(x1-x0)*22/(13*5);
      g+=`<path d="M${(x-l).toFixed(1)} ${y} q${l.toFixed(1)} -30 ${l.toFixed(1)} -30 q0 0 ${l.toFixed(1)} 30 z" class="wfb"/>`
       + `<text x="${x.toFixed(1)}" y="${y-34}" text-anchor="middle" class="wfl">${c}</text>`; }
  }
  return `<svg viewBox="0 0 ${W} ${H}" class="wfsvg" role="img" aria-label="Canaux 1, 6 et 11 en 2,4 GHz">`
    + `<line x1="${x0-8}" y1="${y}" x2="${x1+8}" y2="${y}" class="wfax"/>${g}`
    + `<text x="${x0-8}" y="${y+28}" class="wfc">2,412 GHz</text><text x="${x1+8}" y="${y+28}" text-anchor="end" class="wfc">2,472 GHz</text></svg>`;
}
const tbl=(cols,rows)=>'<div class="tbl nettbl"><table><thead><tr>'+cols.map(function(c){ return '<th>'+esc(c)+'</th>'; }).join('')+
  // Les tableaux larges se replient en fiches sur téléphone : chaque cellule garde son intitulé (data-l).
  '</tr></thead><tbody>'+rows.map(function(r){ return '<tr>'+r.map(function(v,i){
    return '<td data-l="'+esc(cols[i]||'')+'">'+v+'</td>'; }).join('')+'</tr>'; }).join('')+'</tbody></table></div>';
const defs=l=>'<div class="tbl ctt"><table><tbody>'+l.map(function(r){ return '<tr><td>'+esc(r[0])+'</td><td>'+r[1]+'</td></tr>'; }).join('')+'</tbody></table></div>';

function netDoc(sec,hote){
  if(sec==='rj45'){
    hote.append(el('<section class="card"><h2>Les huit fils, dans l\'ordre</h2>'+
      '<p class="hint" style="margin:0">Deux codes de couleur existent, T568A et T568B. Peu importe lequel tu choisis : ce qui compte, c\'est d\'avoir le même aux deux bouts. En France, le B est le plus répandu.</p>'+
      rjSVG('B')+rjSVG('A')+rjTable()+
      '<p class="note">Les paires 1-2 et 3-6 portent le 100 Mbit/s ; en gigabit, les quatre paires travaillent. C\'est pourquoi un câble à deux paires « marche » en 100 Mbit/s et jamais en 1 Gbit/s.</p></section>'));
    hote.append(el('<section class="card"><h2>Droit, croisé, et pourquoi on ne croise plus</h2>'+
      defs([['Câble droit','Même code aux deux extrémités. C\'est le câble normal : poste vers prise, prise vers commutateur.'],
        ['Câble croisé','T568A d\'un côté, T568B de l\'autre. Il servait à relier deux ordinateurs ou deux commutateurs directement.'],
        ['Auto-MDI/X','Depuis le gigabit, tout port détecte et inverse tout seul. Le câble croisé ne sert plus qu\'à du vieux matériel.'],
        ['Longueur maximale','90 m de câble fixe plus 2 × 5 m de cordons, soit 100 m. Au-delà, il faut un commutateur intermédiaire ou de la fibre.']])+'</section>'));
    hote.append(el('<section class="card"><h2>Quelle catégorie choisir</h2>'+
      tbl(['Catégorie','Bande passante','Débit tenu','Pour quoi'],RJ_CAT.map(function(r){ return [esc(r[0]),esc(r[1]),esc(r[2]),esc(r[3])]; }))+
      '<h3 class="bmfam">Blindage</h3>'+
      tbl(['Sigle','Ce qu\'il y a dedans','Où l\'employer'],RJ_BLIND.map(function(r){ return [esc(r[0]),esc(r[1]),esc(r[2])]; }))+
      '<p class="note">Le sigle se lit : blindage général / blindage des paires. U = aucun, F = feuillard, S = tresse. Un câble blindé non relié à la terre est moins bon qu\'un câble non blindé.</p></section>'));
    hote.append(el('<section class="card"><h2>Alimentation par le câble (PoE)</h2>'+
      tbl(['Norme','Puissance','Exemples'],RJ_POE.map(function(r){ return [esc(r[0]),esc(r[1]),esc(r[2])]; }))+
      '<p class="note">L\'écart entre les deux puissances, c\'est ce que le câble dissipe en chaleur sur 100 m. En Cat 5e, un faisceau serré de câbles en PoE++ chauffe : espace-les ou monte en Cat 6A.</p></section>'));
    hote.append(el('<section class="card"><h2>Les six erreurs qui font tomber un lien</h2>'+defs(RJ_ERR)+'</section>'));
    return;
  }
  if(sec==='fibre'){
    hote.append(el('<section class="card"><h2>Monomode ou multimode</h2>'+
      '<p class="hint" style="margin:0">Le monomode a un cœur de 9 µm et un seul chemin pour la lumière : il va loin. Le multimode a un cœur de 50 µm, plusieurs chemins, des émetteurs bon marché : il va vite mais pas loin.</p>'+
      tbl(['Type','Cœur / gaine','Couleur','Portée et longueurs d\'onde'],FIB_TYPES.map(function(r){ return r.map(esc); }))+
      '<p class="note">La couleur de la gaine est une convention, pas une obligation : vérifie toujours le marquage imprimé sur le câble.</p></section>'));
    hote.append(el('<section class="card"><h2>Connecteurs</h2>'+
      tbl(['Modèle','Forme','Où on le trouve'],FIB_CONN.map(function(r){ return r.map(esc); }))+
      '<p class="note">Le polissage compte autant que la forme : <b>UPC</b> (corps bleu) est poli droit, <b>APC</b> (corps vert) à 8°. On ne relie jamais un APC à un UPC.</p></section>'));
    hote.append(el('<section class="card"><h2>Ce que la lumière perd en route</h2>'+
      tbl(['Élément','Perte'],FIB_PERTE.map(function(r){ return r.map(esc); }))+
      '<p class="note">Exemple : 3 km de monomode à 1310 nm (1,05 dB), deux soudures (0,2 dB) et deux paires de connecteurs (0,8 dB) font environ 2 dB. Avec un module qui émet à −8 dBm et reçoit jusqu\'à −20 dBm, il reste 10 dB de marge : largement de quoi vieillir.</p></section>'));
    hote.append(el('<section class="card"><h2>Les règles à ne pas oublier</h2>'+defs(FIB_REG)+'</section>'));
    return;
  }
  if(sec==='wifi'){
    hote.append(el('<section class="card"><h2>Les normes, de la plus vieille à la plus récente</h2>'+
      tbl(['Norme','Bandes','Débit théorique','Ce qu\'elle apporte'],WIFI_NORMES.map(function(r){ return r.map(esc); }))+
      '<p class="note">Le débit annoncé est la somme de tous les flux dans des conditions parfaites. En vrai, compte 40 à 60 %, partagés entre tous les appareils de la borne.</p></section>'));
    hote.append(el('<section class="card"><h2>Trois canaux seulement en 2,4 GHz</h2>'+
      '<p class="hint" style="margin:0">Treize canaux affichés, mais chacun déborde sur ses voisins. Seuls 1, 6 et 11 ne se marchent pas dessus.</p>'+
      wifiCanaux()+
      tbl(['Bande','Canaux','Ce qu\'il faut savoir'],WIFI_BANDES.map(function(r){ return r.map(esc); }))+'</section>'));
    hote.append(el('<section class="card"><h2>Régler une installation</h2>'+defs(WIFI_REG)+'</section>'));
    return;
  }
  if(sec==='ip'){
    hote.append(el('<section class="card" id="ipCard"><h2>Masque, réseau, nombre de machines</h2>'+
      '<p class="hint" style="margin:0">Entre une adresse et un préfixe : le réseau, la plage utilisable et la diffusion se déduisent.</p>'+
      '<div class="ccin"><label class="ccf" for="ipA"><span class="ccl">Adresse IP</span>'+
        '<input id="ipA" inputmode="decimal" autocomplete="off" spellcheck="false" value="192.168.1.50"></label>'+
        '<label class="ccf" for="ipM"><span class="ccl">Préfixe</span><select id="ipM"></select></label></div>'+
      '<div class="ccres" id="ipRes" aria-live="polite"></div>'+
      '<p class="note">Le masque dit où s\'arrête le réseau et où commencent les machines. Deux appareils ne se parlent directement que s\'ils tombent dans le même réseau ; sinon tout passe par la passerelle.</p></section>'));
    const sel=hote.querySelector('#ipM'), zr=hote.querySelector('#ipRes'), za=hote.querySelector('#ipA');
    let opts=''; for(let i=8;i<=30;i++){ const m=[0,0,0,0]; for(let b=0;b<32;b++) if(b<i) m[b>>3]|=128>>(b&7);
      opts+='<option value="'+i+'"'+(i===24?' selected':'')+'>/'+i+' — '+m.join('.')+'</option>'; }
    sel.innerHTML=opts;
    function calcIp(){
      const p=za.value.trim().split('.').map(Number), n=+sel.value;
      if(p.length!==4||p.some(function(x){ return !isFinite(x)||x<0||x>255; })){
        zr.innerHTML='<p class="ccvide">Donne une adresse du genre 192.168.1.50.</p>'; return; }
      const ip=((p[0]<<24)>>>0)+(p[1]<<16)+(p[2]<<8)+p[3];
      const masque=n===0?0:(0xFFFFFFFF<<(32-n))>>>0;
      const res=(ip&masque)>>>0, dif=(res|(~masque>>>0))>>>0, nb=Math.pow(2,32-n)-2;
      const txt=function(v){ return [(v>>>24)&255,(v>>>16)&255,(v>>>8)&255,v&255].join('.'); };
      const li=function(l,v,u){ return '<div class="ccr"><span class="ccrl">'+esc(l)+'</span><strong>'+esc(v)+(u?' <i>'+esc(u)+'</i>':'')+'</strong></div>'; };
      zr.innerHTML=li('Masque',txt(masque))+li('Adresse du réseau',txt(res))+
        li('Première machine',txt(res+1))+li('Dernière machine',txt(dif-1))+
        li('Diffusion',txt(dif))+li('Machines possibles',fmt(nb,0));
    }
    za.addEventListener('input',calcIp); sel.addEventListener('change',calcIp); calcIp();
    hote.append(el('<section class="card"><h2>Les adresses qu\'on peut utiliser chez soi</h2>'+
      tbl(['Plage','De … à …','Ce qu\'elle vaut'],IP_PRIV.map(function(r){ return r.map(esc); }))+
      '<p class="note">Ces adresses ne sortent jamais sur Internet : la box les traduit (NAT). C\'est pour cela que deux réseaux domestiques peuvent utiliser 192.168.1.0 sans se gêner — mais pas deux réseaux qu\'on relie par un VPN.</p></section>'));
    hote.append(el('<section class="card"><h2>Les ports qu\'on croise tout le temps</h2>'+
      tbl(['Port','Service','À quoi il sert'],IP_PORTS.map(function(r){ return r.map(esc); }))+'</section>'));
    hote.append(el('<section class="card"><h2>Dépanner dans l\'ordre</h2>'+defs(IP_DEP)+
      '<p class="note">Chaque étape élimine une couche. En sautant des étapes, on change la box alors que le câble est pincé derrière le meuble.</p></section>'));
    return;
  }
}



function ftCard(){
  const dispo=!!ftPont('ftpDemarrer');
  const c=ftReglages(), k=ftClient();
  const champ=(id,lib,val,type,ph)=>'<label class="ccf" for="'+id+'"><span class="ccl">'+esc(lib)+'</span>'+
    '<input id="'+id+'" type="'+(type||'text')+'" autocomplete="off" autocapitalize="none" spellcheck="false" value="'+esc(val==null?'':String(val))+'"'+(ph?' placeholder="'+esc(ph)+'"':'')+'></label>';
  const detail=(t,x,id)=>'<details class="sec ftsec"'+(id?' id="'+id+'"':'')+'><summary>'+t+'</summary><div class="secb">'+x+'</div></details>';
  const pan=(k,t,x)=>'<section class="card ftpan" id="ftPan-'+k+'" role="tabpanel" aria-labelledby="ftOng-'+k+'" hidden><h2'+(k==='reg'?'':' class="ftinv"')+'>'+t+'</h2>'+x+'</section>';
  // Trois endroits, trois questions : avec qui je partage, ce qui est passé, comment c'est réglé.
  return '<div class="ftecran" id="ftCard">'+
  '<div class="subnav ftong" role="tablist" aria-label="Transfert de fichiers">'+[['part','Partager'],['tr','Transferts'],['reg','Réglages']].map(x=>'<button type="button" role="tab" id="ftOng-'+x[0]+'" data-fto="'+x[0]+'" aria-selected="false" aria-controls="ftPan-'+x[0]+'">'+x[1]+'</button>').join('')+'</div>'+
  // une demande d'accord se voit quel que soit l'onglet
  '<div class="ftdem" id="ftDem" hidden></div><div class="ftapps" id="ftAtt" role="alert"></div>'+

  pan('part','Partager des fichiers',
    (window.FT_DEMO?'<p class="note">Démonstration : appareils et fichiers inventés, rien n\'est partagé.</p>':'')+
    (dispo?'':'<p class="ccwarn">Cet écran a besoin de l\'application Android : seule elle peut ouvrir un partage sur le réseau. Dans le navigateur, les réglages se préparent mais le partage ne démarre pas.</p>')+
    '<div class="ftvif" id="ftVif" aria-live="polite"></div>'+
    '<div class="ftetat" id="ftEtat"></div><div class="ftchoix" id="ftChoix"></div>'+
    '<button class="ftgo" id="ftGo" type="button" data-a="ouvrirPartage">Ouvrir le partage</button><button class="ftgo second" id="ftRj" type="button" data-a="rejoindre">Rejoindre un autre téléphone</button><div class="ftrj" id="ftRjZ" role="status"></div>'+
    '<div class="ftapps" id="ftApps"></div>'+
    '<div class="ftfich" id="ftFich"><button class="ftgo" type="button" data-a="ajouter"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>Ajouter des fichiers</button>'+
    '<div><h3 class="fth3">Ce que les autres peuvent prendre</h3><div class="ftliste" id="ftListe"></div></div></div>'+
    '<div class="ftls" id="ftLs" hidden>'+
      '<div class="fthead"><h3>Appareils LocalSend à proximité</h3><button class="btn" type="button" data-a="lsChercher">Rechercher</button></div>'+
      '<p class="note" id="ftLsQui"></p><div class="ftliste" id="ftLsListe"></div><p class="ftmsg" id="ftLsMsg"></p>'+
      detail('Appareil introuvable ou protégé par un code',
        '<div class="ccin">'+champ('ftLsIp','Adresse de l\'appareil','','text','192.168.1.30')+champ('ftLsPinD','PIN de l\'appareil (si demandé)','','text')+'</div>'+
        '<div class="ftacts"><button class="btn" type="button" data-a="lsAjouter">Ajouter cet appareil</button></div>'+
        '<p class="note">L\'adresse s\'affiche dans LocalSend sur l\'autre appareil (Réception, en touchant le nom). Le PIN n\'est utile que si l\'autre appareil en a mis un.</p>')+
    '</div>'+
    '<details class="sec ftsec" id="ftVers"><summary>Envoyer vers un NAS ou un serveur FTP</summary><div class="secb ftvue" data-md="env">'+
      '<p class="hint" style="margin:0">Seulement si un serveur FTP tourne déjà en face. Coche les fichiers à envoyer dans la liste.</p>'+
      '<div class="ccin">'+champ('ftcHote','Adresse du serveur',k.hote,'text','192.168.1.20')+champ('ftcPort','Port',k.port)+'</div>'+
      '<div class="ccin">'+champ('ftcUser','Identifiant',k.utilisateur)+champ('ftcPass','Mot de passe',k.motDePasse,'password')+champ('ftcDir','Dossier distant',k.chemin,'text','/')+'</div>'+
      '<div class="ftacts"><button class="btn" type="button" data-a="tester">Tester la connexion</button>'+
        '<button class="btn solid" type="button" data-a="envoyer">Envoyer les fichiers cochés</button></div>'+
      '<p class="ftmsg" id="ftcMsg"></p><div class="ftdist" id="ftcDist"></div>'+
    '</div></details>')+

  pan('tr','Transferts','<div id="ftTr"></div>')+

  pan('reg','Réglages du partage','<div class="ftregl" id="ftReg"><div id="ftProt"></div>'+
      '<label class="ftcase"><input type="checkbox" id="ftAcc"'+(c.accord?' checked':'')+'> <span>Demander mon accord pour chaque nouvel appareil</span></label>'+
      '<label class="ftcase"><input type="checkbox" id="ftEcr"'+(c.ecriture?' checked':'')+'> <span>Laisser les autres déposer des fichiers ici</span></label>'+
      '<label class="ccf" for="ftMin"><span class="ccl">Fermer tout seul, sans échange, après</span><select id="ftMin">'+[[5,'5 minutes'],[15,'15 minutes'],[60,'1 heure'],[0,'Jamais']].map(x=>'<option value="'+x[0]+'"'+(c.minutes===x[0]?' selected':'')+'>'+x[1]+'</option>').join('')+'</select></label>'+
      '<p class="note">Pris en compte à la prochaine ouverture du partage.</p>'+
      detail('LocalSend',
        '<label class="ftcase"><input type="checkbox" id="ftLsOn"'+(c.localsend?' checked':'')+'> <span>Compatible LocalSend : les appareils qui ont l\'appli LocalSend voient ce téléphone</span></label>'+
        '<div class="ccin">'+champ('ftLsNom','Nom sur le réseau',c.alias,'text','Nom du téléphone')+champ('ftLsPin','Code PIN (facultatif)',c.pin,'text')+'</div>'+
        '<label class="ftcase"><input type="checkbox" id="ftLsAuto"'+(c.accordAuto?' checked':'')+'> <span>Accepter les envois LocalSend sans demander (seulement avec un code PIN)</span></label>'+
        '<p class="note">Avec un PIN, l\'appareil d\'en face doit le saisir avant d\'envoyer.</p>')+
      detail('Logiciels FTP',
        '<label class="ftcase"><input type="checkbox" id="ftFtp"'+(c.ftp?' checked':'')+'> <span>Ouvrir aussi un serveur FTP (FileZilla, WinSCP, Explorateur Windows)</span></label>'+
        '<div id="ftFtpZ"'+(c.ftp?'':' hidden')+'><div class="ccin">'+champ('ftPort','Port',c.port)+champ('ftUser','Identifiant',c.utilisateur)+champ('ftPass','Mot de passe (6 caractères au moins)',c.motDePasse)+'</div>'+
        '<label class="ftcase"><input type="checkbox" id="ftTls"'+(c.tls?' checked':'')+'> <span>Refuser les logiciels qui ne chiffrent pas</span></label>'+
        '<p class="note">Le FTP ordinaire fait passer le mot de passe et les fichiers en clair. FileZilla et WinSCP savent chiffrer (« FTP explicite sur TLS ») ; l\'Explorateur Windows, non. Le partage par navigateur est plus sûr.</p></div>')+
    '</div><h3 class="fth3">Aide</h3>'+
    detail('Comment ça marche','<div id="ftAide"></div>')+
    detail('Ça ne marche pas : vérifier point par point','<button class="btn" type="button" data-a="diag">Lancer la vérification</button><div class="ftcheck" id="ftCheck"></div>'+
      '<p class="note">La vérification regarde ce que l\'application voit : le pont avec Android, l\'adresse Wi-Fi, le port, la page navigateur et le dossier. Ce qui s\'affiche en rouge dit où chercher.</p>')+
    detail('Journal technique','<div class="ftlog" id="ftLog"></div><p class="note" id="ftDossier"></p>'))+
  '</div>';
}

let FT_ONG='';   // l'onglet où l'on était, tant que l'appli est ouverte

function ftBind(view){
  const card=view.querySelector('#ftCard'); if(!card) return;
  const dispo=!!ftPont('ftpDemarrer');
  const zEtat=card.querySelector('#ftEtat'), bGo=card.querySelector('#ftGo'), zAide=card.querySelector('#ftAide'),
        zListe=card.querySelector('#ftListe'), zLog=card.querySelector('#ftLog'), zDoss=card.querySelector('#ftDossier'),
        zMsg=card.querySelector('#ftcMsg'), zDist=card.querySelector('#ftcDist'),
        zDem=card.querySelector('#ftDem'), zLs=card.querySelector('#ftLs'), zLsListe=card.querySelector('#ftLsListe'),
        zLsQui=card.querySelector('#ftLsQui'), zLsMsg=card.querySelector('#ftLsMsg');
  const zFich=card.querySelector('#ftFich'), dVers=card.querySelector('#ftVers');
  const zChoix=card.querySelector('#ftChoix'), zApps=card.querySelector('#ftApps'), zAtt=card.querySelector('#ftAtt'); let etape='', bruit='';
  const zTr=card.querySelector('#ftTr'), zVif=card.querySelector('#ftVif'), zProt=card.querySelector('#ftProt'); let filtre='', plie='';
  let apSur=false, apTape=null, rj=null; const MINI={}, ATT={}; let demVue=null, etat=null, coches={}, qr=true, vu=false;
  // on ne touche à l'écran que si quelque chose a changé : rien ne saute sous le doigt
  const poser=(z,h)=>{ if(z.__h!==h&&!((z===zChoix||z===zEtat)&&z.contains(document.activeElement)&&document.activeElement.tagName==='INPUT'&&document.activeElement.type!=='checkbox')){ z.__h=h; z.innerHTML=h; } };
  const cocher=()=>dVers.open||!!(etat&&etat.actif&&etat.ls&&(etat.ls.appareils||[]).length);
  dVers.addEventListener('toggle',()=>rafraichir());

  function lireReglages(){
    const c=Object.assign(ftReglages(),{port:Math.round(parse(card.querySelector('#ftPort').value))||FT_DEF.port,
      utilisateur:card.querySelector('#ftUser').value.trim(), motDePasse:card.querySelector('#ftPass').value,
      ecriture:card.querySelector('#ftEcr').checked, accord:card.querySelector('#ftAcc').checked, minutes:+card.querySelector('#ftMin').value,
      ftp:card.querySelector('#ftFtp').checked, tls:card.querySelector('#ftTls').checked,
      localsend:card.querySelector('#ftLsOn').checked, alias:card.querySelector('#ftLsNom').value.trim(), pin:card.querySelector('#ftLsPin').value.trim(), accordAuto:card.querySelector('#ftLsAuto').checked});
    if(c.port<1024||c.port>65535) c.port=FT_DEF.port;
    store('ftCfg',JSON.stringify(c)); return c;
  }
  function lireClient(){
    const k={hote:card.querySelector('#ftcHote').value.trim(),
      port:Math.round(parse(card.querySelector('#ftcPort').value))||21,
      utilisateur:card.querySelector('#ftcUser').value.trim(),
      motDePasse:card.querySelector('#ftcPass').value,
      chemin:card.querySelector('#ftcDir').value.trim()};
    store('ftCli',JSON.stringify(k)); return k;
  }

  const IC=d=>'<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'+d+'</svg>';
  const IC_QR=IC('<path d="M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2.500v2.500H14zM20 14v2.500M17 20h3v-1"/>'), IC_ENV=IC('<path d="M12 15V4M8 8l4-4 4 4M5 13v6h14v-6"/>'), IC_SUP=IC('<path d="M5 7h14M9.500 7V4.500h5V7M7 7l1 13h8l1-13"/>');
  // ---------- onglets ----------
  function onglet(k,geste){ FT_ONG=k; card.querySelectorAll('[data-fto]').forEach(b=>b.setAttribute('aria-selected',b.dataset.fto===k)); card.querySelectorAll('.ftpan').forEach(x=>{ x.hidden=x.id!=='ftPan-'+k; });
    if(geste){ const b=card.querySelector('[data-fto="'+k+'"]'); b.scrollIntoView({inline:'nearest',block:'nearest'}); if(scrollY>0) scrollTo(0,0); } rafraichir(); }

  // ---------- ce qui est passé, ce qui passe ----------
  const IC_BAS=IC('<path d="M12 4v13M6.500 11.500 12 17l5.500-5.500M5 20.500h14"/>'), IC_HAUT=IC('<path d="M12 20V7M6.500 12.500 12 7l5.500 5.500M5 3.500h14"/>'), IC_STOP=IC('<path d="M12 7.500v5.500M12 16.500v.010M12 3.500 21.500 20h-19z"/>');
  const jour=t=>{ const d=new Date(t), a=new Date(), n=Math.round((new Date(a.getFullYear(),a.getMonth(),a.getDate())-new Date(d.getFullYear(),d.getMonth(),d.getDate()))/864e5); return n<=0?'Aujourd\'hui':n===1?'Hier':d.toLocaleDateString('fr-FR',n<300?{weekday:'long',day:'numeric',month:'long'}:{day:'numeric',month:'long',year:'numeric'}).replace(/^./,x=>x.toUpperCase()); };
  const heure=t=>{ const d=new Date(t); return d.getHours()+' h '+('0'+d.getMinutes()).slice(-2); }, plur=(n,m)=>n+' '+m+(n>1?'s':''), pour100=x=>x.taille>0?Math.min(100,Math.round(x.fait*100/x.taille)):0;
  const vuLe=()=>+(store('ftVuLe')||0);
  function poserTransferts(){
    const T=etat&&etat.transferts||[], C=T.filter(x=>x.etat==='cours'), F=T.filter(x=>x.etat!=='cours'), ici=FT_ONG==='tr';
    if(ici&&F.length&&F[0].quand>vuLe()) store('ftVuLe',String(F[0].quand));
    const neufs=F.filter(x=>x.sens==='recu'&&x.etat==='fini'&&x.quand>vuLe()).length;
    // le nombre de fichiers arrivés, sur l'onglet
    const b=card.querySelector('[data-fto=tr]'), m=ici?0:C.length||neufs; if(+(b.dataset.nb||0)!==m){ b.dataset.nb=m; b.innerHTML='Transferts'+(m?'<b class="ftnb">'+m+'</b>':''); b.setAttribute('aria-label',m?'Transferts, '+(C.length?m+' en cours':plur(m,'nouveau').replace('nouveaus','nouveaux')):'Transferts'); if(b.parentNode.__caler) b.parentNode.__caler(); }
    const x=C[0]; poser(zVif,x?'<button type="button" class="ftvl" data-a="voirTr"><span><b>'+esc(x.nom)+'</b><i>'+(x.sens==='recu'?'Arrive de ':'Part vers ')+esc(x.qui)+(C.length>1?' · et '+plur(C.length-1,'autre'):'')+'</i></span><em>'+(x.taille>0?pour100(x)+' %':octets(x.fait))+'</em>'+barre(x)+'</button>'
      :neufs?'<button type="button" class="ftvl" data-a="voirTr"><span><b>'+plur(neufs,'fichier')+' '+(neufs>1?'reçus':'reçu')+'</b><i>'+esc(F.filter(y=>y.sens==='recu')[0].nom)+'</i></span><em>Voir</em></button>':'');
    if(!ici) return;
    if(!T.length){ poser(zTr,'<div class="ftvide">'+IC('<path d="M8 4v14M4 14l4 4 4-4M16 20V6M12 10l4-4 4 4"/>')+'<b>Rien pour l\'instant</b><p>Ce que tu reçois et ce que les autres prennent s\'affichera ici.</p><button type="button" class="ftgo" data-a="allerPart">'+(etat&&etat.actif?'Voir le partage':'Partager des fichiers')+'</button></div>'); return; }
    const noms={}; (etat.fichiers||[]).forEach(f=>{ noms[f.nom]=1; });
    let h=C.length?'<h3 class="fth3">En cours</h3><div class="fttl">'+C.map(x=>'<div class="ftt">'+rond(x)+'<span class="fttx"><b>'+esc(x.nom)+'</b><i>'+(x.sens==='recu'?'Arrive de ':'Part vers ')+esc(x.qui)+'</i><i>'+octets(x.fait)+(x.taille>0?' sur '+octets(x.taille):'')+'</i>'+barre(x)+'</span></div>').join('')+'</div>':'';
    if(F.length){ const n=k=>F.filter(x=>x.sens===k).length, r=n('recu'), e=n('envoye'); if(filtre&&!n(filtre)) filtre='';
      if(r&&e) h+='<div class="seg ftnet" role="group" aria-label="Afficher">'+[['','Tout'],['recu','Reçus '+r],['envoye','Envoyés '+e]].map(x=>'<button type="button" data-tf="'+x[0]+'" aria-pressed="'+(filtre===x[0])+'">'+x[1]+'</button>').join('')+'</div>';
      let j=''; F.filter(x=>!filtre||x.sens===filtre).forEach(x=>{ const k=jour(x.quand); if(k!==j){ h+=(j?'</div>':'')+'<h3 class="fth3">'+k+'</h3><div class="fttl">'; j=k; }
        const la=!!noms[x.nom], bon=x.etat==='fini', o=plie===x.id, N=esc(x.nom);
        h+='<div class="fttz"><button type="button" class="ftt" data-tl="'+esc(x.id)+'" aria-expanded="'+o+'">'+rond(x)+'<span class="fttx"><b>'+N+'</b><i>'+(bon?(x.sens==='recu'?'Reçu de ':'Envoyé à '):(x.raison||'Interrompu')+(x.sens==='recu'?' · de ':' · vers '))+esc(x.qui)+'</i><i>'+octets(bon?x.taille:x.fait)+' · '+heure(x.quand)+'</i></span></button>'+
          (o?'<div class="ftta">'+(bon&&la?'<button type="button" class="btn solid" data-f="ouvrir" data-n="'+N+'">'+(peutVoir(x.nom)?'Voir':'Ouvrir')+'</button><button type="button" class="btn" data-f="partager" data-n="'+N+'">Partager</button>':bon?'<p class="note">Ce fichier n\'est plus dans le partage.</p>':'')+'<button type="button" class="btn" data-a="oublier" data-id="'+esc(x.id)+'">Retirer de la liste</button></div>':'')+'</div>'; });
      h+='</div><button type="button" class="ftefface" data-a="oublierTout">Effacer la liste</button>'; }
    poser(zTr,h);
  }
  const barre=x=>x.taille>0?'<u class="ftjauge" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow="'+pour100(x)+'"><u style="width:'+pour100(x)+'%"></u></u>':'';
  const rond=x=>'<span class="ftr '+(x.etat==='echec'?'non':x.sens)+'">'+(x.etat==='echec'?IC_STOP:x.sens==='recu'?IC_BAS:IC_HAUT)+'</span>';
  const prot=c=>'<button type="button" class="ftprot" data-a="renforce" role="switch" aria-checked="'+c.renforce+'"><span><b>Protection renforcée</b><small>Tout est chiffré, et tu compares 6 chiffres sur les deux écrans</small></span><i class="tgl'+(c.renforce?' on':'')+'"><i></i></i></button>';
  const conseil=c=>c.reseau==='direct'&&!c.internet?['Ton propre Wi-Fi est déjà chiffré, avec un mot de passe neuf : la protection simple suffit.',0]:CONSEIL[etat&&etat.securite]||CONSEIL.inconnu;

  function rafraichir(){
    etat=dispo?ftpJson('ftpEtat'):null;
    const actif=!!(etat&&etat.actif);
    card.classList.toggle('ouvert',actif);
    bGo.hidden=actif; bGo.disabled=!dispo; zFich.hidden=!etat;
    poserTransferts(); { const c=ftReglages(); poser(zProt,prot(c)+'<p class="note">'+esc(conseil(c)[0])+'</p>'); }
    if(!etat){ poser(zEtat,'<p class="ftoff">Le partage a besoin de l\'application Android.</p>'); poser(zAide,ftAnim()); return; }
    const ad=etat.adresses||[], c=ftReglages(), n=etat.connectes||0;
    poserChoix(actif,c); poserRejoindre(actif); poserApps(actif);
    if(actif){
      const A=etat.acces||{}, w=etat.wifi||{}, direct=w.etat==='ouvert', cree=c.reseau==='direct'&&!c.internet, P=etat.ap||{}, veutAp=c.reseau==='direct'&&c.internet, apOk=veutAp&&(P.etat==='ouvert'||apSur), ap=apOk&&c.apNom;
      // dès qu'un appareil est entré, le code a fait son travail : il se replie tout seul
      if(n&&!vu){ vu=true; qr=false; } if(!n) vu=false;
      const url=ftUrl(etat), ftp=etat.port&&ad.length?('ftp://'+ad[0]+':'+etat.port):'', site=!!etat.portWeb, lien=url?url+'/#p='+(A.secret||''):'';
      const deux=direct||ap, sur=etape||(direct&&!w.clients||ap&&!n?'wifi':'page');
      const wifiQr=direct?[w.nom,w.motDePasse]:ap?[c.apNom,c.apMdp]:null, ech=x=>String(x).replace(/([\\;,:"])/g,'\\$1');
      let h='<div class="ftbar"><span class="ftpuce" aria-hidden="true"></span><span class="ftbt"><b>'+(n?n+(n>1?' appareils reliés':' appareil relié'):'Partage ouvert')+'</b><i>'+(A.renforce?'Tout est chiffré':'Protégé par un code')+(etat.fermeDans>0?' · se ferme dans '+etat.fermeDans+' min':'')+'</i></span>'+
        '<button type="button" class="ftic" data-a="qr" aria-expanded="'+qr+'" aria-label="Code à scanner">'+IC_QR+'</button><button type="button" class="btn" data-a="fermer">Arrêter</button></div>';
      if(cree&&!direct) h+='<div class="ftwifi"><p><b>'+(w.etat==='ouvre'?'Création du Wi-Fi…':'Le Wi-Fi direct n\'est pas ouvert')+'</b>'+(w.raison?esc(w.raison):'')+'</p>'+(w.etat==='ouvre'?'':'<button type="button" class="btn" data-a="wifiOuvrir">Réessayer</button>')+'</div>';
      if(veutAp&&!apOk) h+='<div class="ftwifi"><p><b>'+(P.etat==='ouvre'?'Le point d\'accès s\'allume…':'Allume le point d\'accès')+'</b>'+(P.etat==='ouvre'?'':(P.raison?esc(P.raison)+' ':'')+'Dès qu\'il est allumé, le code s\'affiche ici tout seul.')+'</p>'+(P.etat==='ouvre'?'':(P.possible&&P.autorise&&!P.raison?'<button type="button" class="btn solid" data-a="apOuvrir">Allumer</button>':'<button type="button" class="btn solid" data-a="wifiReglage">Ouvrir le réglage</button>')+'<button type="button" class="btn" data-a="apSur">C\'est déjà allumé</button>')+'</div>';
      else if(veutAp&&!c.apNom) h+='<div class="ftwifi"><p><b>Point d\'accès allumé</b>Recopie son nom et son mot de passe, une seule fois. Android les affiche dans le réglage du point d\'accès et ne les donne pas aux applis.</p>'+apChamps(c)+'<button type="button" class="btn solid" data-a="apNoms">Afficher le code</button><button type="button" class="btn" data-a="wifiReglage">Voir le réglage</button></div>';
      if(qr&&(cree?direct:veutAp?ap:true)){
        if(deux) h+='<div class="seg ftetp" role="group" aria-label="Étape"><button type="button" data-et="wifi" aria-pressed="'+(sur==='wifi')+'">1 · Le Wi-Fi</button><button type="button" data-et="page" aria-pressed="'+(sur==='page')+'">2 · Les fichiers</button></div>';
        if(deux&&sur==='wifi') h+='<div class="ftqr">'+qrSvg('WIFI:T:WPA;S:'+ech(wifiQr[0])+';P:'+ech(wifiQr[1])+';'+(lien?'U:'+ech(lien)+';':'')+';',224)+'<p>À scanner avec l\'appareil photo, ou avec la Caisse : elle ouvre alors aussi les fichiers.</p></div><div class="ftcode"><span>Wi-Fi<b>'+esc(wifiQr[0])+'</b></span><span>Mot de passe<b>'+esc(wifiQr[1])+'</b></span></div>'+
          (ap?'<p class="note">L\'autre appareil a Internet par tes données mobiles. <button type="button" class="ftmot" data-a="apOublier">Le nom ou le mot de passe a changé</button></p>':'')+(direct?'<p class="note">Il affichera peut-être « Pas d\'accès à Internet ». C\'est normal : choisis <b>Rester connecté</b> (ou « Utiliser quand même »).'+(w.clients?' <b>'+w.clients+' appareil'+(w.clients>1?'s':'')+' sur ce Wi-Fi.</b>':'')+'</p>':'');
        else if(url) h+='<div class="ftqr">'+qrSvg(lien,200)+'<p>'+(A.renforce?'À scanner une seule fois : le code change ensuite.':'L\'autre appareil scanne ce code, et il entre.')+'</p></div>'+
          (A.renforce?'<button type="button" class="btn ftlien" data-a="associer">Relier un ordinateur sans appareil photo</button><p class="note">Sur l\'ordinateur, ouvre <b>'+esc(url.replace('http://',''))+'</b> : un code QR s\'affiche, que ce téléphone vient lire.</p>'
            :'<div class="ftcode"><button type="button" data-a="copier"><span>Ou tape l\'adresse<b>'+esc(url.replace('http://',''))+'</b></span></button><span>puis le code<b class="ftsix">'+esc((A.code||'').replace(/(...)(...)/,'$1 $2'))+'</b></span></div>');
        else h+='<p class="ftoff">En attente du Wi-Fi…</p>';
      }
      poser(zEtat,h);
      poser(zAide,ftAnim()+'<ol class="ftpas"><li>Les deux appareils sont sur <b>le même Wi-Fi</b>, celui d\'ici ou celui que ce téléphone crée.</li><li>En face, scanne le code, ou tape l\'adresse puis les 6 chiffres.</li><li>Ce que tu ajoutes ici apparaît là-bas tout seul, et ce qui est déposé là-bas arrive dans ta liste.</li>'+
        (ftp?'<li>Pour un logiciel FTP : <b>'+esc(ftp)+'</b>, identifiant <b>'+esc(c.utilisateur||'(aucun)')+'</b>, mot de passe <b>'+esc(c.motDePasse)+'</b>.</li>':'')+'</ol>'+
        (ad.length>1?'<p class="note">Autres adresses : '+ad.slice(1).map(a=>esc(a+':'+etat.portWeb)).join(' · ')+'</p>':''));
    } else {
      qr=true; vu=false; etape=''; apSur=false;
      poser(zEtat,etat.erreur?'<p class="ftoff">'+esc(etat.erreur)+'</p>':'');
      poser(zAide,ftAnim()+'<ol class="ftpas"><li>Tu ouvres le partage.</li><li>En face, on scanne le code.</li><li>Les fichiers passent dans le navigateur, dans les deux sens. Rien à installer.</li></ol>');
    }
    zDoss.textContent=(etat.prive?'Rangés dans le dossier de l\'application : ':'Rangés dans : ')+etat.dossier;
    const f=etat.fichiers||[], coche=cocher();
    zFich.firstElementChild.classList.toggle('second',!actif||c.reseau==='direct'&&c.internet&&!(c.apNom&&(apSur||(etat.ap||{}).etat==='ouvert')));   // une seule action pleine : ouvrir, puis ajouter
    poser(zListe,f.length?f.map(function(x){ const N=esc(x.nom);
      return '<div class="ftf">'+(coche&&x.taille>=0?'<label class="ftcase"><input type="checkbox" data-ck="'+N+'"'+(coches[x.nom]?' checked':'')+' aria-label="Choisir '+N+'"></label>':'')+
        (x.taille<0?'<span class="ftfn">'+N+'<i>dossier</i></span>'
        :'<button type="button" class="ftfn ftavec" data-f="ouvrir" data-n="'+N+'">'+(ftPont('ftpApercu')?vigne(x):'')+'<span>'+N+'<i>'+octets(x.taille)+'</i></span></button>'+
          '<button class="ftic" type="button" data-f="partager" data-n="'+N+'" aria-label="Partager '+N+'">'+IC_ENV+'</button>'+
          '<button class="ftic" type="button" data-f="suppr" data-n="'+N+'" aria-label="Supprimer '+N+'">'+IC_SUP+'</button>')+'</div>';
    }).join(''):'<p class="hint" style="margin:0">Rien pour l\'instant. Ajoute ce que tu veux donner.</p>');
    vignettes(f); rendreLocalSend(actif);
    const j=etat.journal||[];
    poser(zLog,j.length?j.map(function(l){ return '<div class="ftlg">'+esc(l)+'</div>'; }).join(''):'<p class="hint" style="margin:0">Rien à signaler.</p>');
  }

  const apChamps=c=>'<div class="ccin"><label class="ccf" for="ftApN"><span class="ccl">Nom du Wi-Fi</span><input id="ftApN" autocomplete="off" autocapitalize="none" value="'+esc(c.apNom)+'"></label><label class="ccf" for="ftApM"><span class="ccl">Mot de passe</span><input id="ftApM" autocomplete="off" autocapitalize="none" value="'+esc(c.apMdp)+'"></label></div>';
  const RJ={demande:['Android te demande d\'accepter ce Wi-Fi','Touche le nom du réseau, puis Connecter.'],relie:['Relié à l\'autre téléphone','La page s\'ouvre…'],ouvert:['Chez l\'autre téléphone','']};
  function poserRejoindre(actif){
    const b=card.querySelector('#ftRj'); b.hidden=actif||!dispo||!ftPont('ftpRejoindre');
    poser(card.querySelector('#ftRjZ'),!rj?'':rj.etat==='manuel'?'<div class="ftwifi"><p><b>Rejoins d\'abord ce Wi-Fi</b>Avant Android 10, une appli ne peut pas le faire pour toi. Ouvre les réglages Wi-Fi, choisis ce réseau, puis reviens ici.</p><div class="ftcode"><span>Wi-Fi<b>'+esc(rj.ssid)+'</b></span><span>Mot de passe<b>'+esc(rj.motDePasse)+'</b></span></div>'+(rj.url?'<button type="button" class="btn solid" data-a="rjPage">C\'est fait, ouvrir les fichiers</button>':'')+'</div>'
      :rj.etat==='erreur'?'<p class="ccwarn">'+esc(rj.texte)+'</p>':RJ[rj.etat]?'<div class="ftwifi"><p><b>'+RJ[rj.etat][0]+'</b>'+RJ[rj.etat][1]+'</p></div>':'');
  }
  function lireCode(t){   // le code d'un partage : le Wi-Fi et la page, ou la page seule
    const v=k=>{ const m=new RegExp('[:;]'+k+':((?:\\\\.|[^;\\\\])*)').exec(t); return m?m[1].replace(/\\(.)/g,'$1'):''; };
    if(/^WIFI:/i.test(t)) return {ssid:v('S'),motDePasse:v('P'),url:v('U')};
    return /^http:\/\/\d+\.\d+\.\d+\.\d+:\d+\/#p=/.test(t)?{ssid:'',motDePasse:'',url:t}:null;
  }
  function rejoindre(){
    if(typeof ftLireCode!=='function'){ toast('La lecture de code n\'est pas installée ici.'); return; }
    ftLireCode('Vise le code affiché sur l\'autre téléphone.').then(t=>{ if(!t) return; const o=lireCode(t); if(!o||!o.ssid&&!o.url){ toast('Ce n\'est pas le code d\'un partage.'); return; }
      rj=Object.assign({etat:'demande'},o); ftpAppel('ftpRejoindre',JSON.stringify(o)); rafraichir(); }); }
  window.__ftRejoint=r=>{ if(!card.isConnected) return; if(r.etat==='relie'&&rj&&!rj.url){ toast('Relié. Vise maintenant le deuxième code, « Les fichiers ».'); rj=null; } else if(r.etat==='ferme'){ rj=null; if(r.texte) toast(r.texte); } else rj=Object.assign(rj||{},{etat:r.etat,texte:r.texte}); if(r.etat==='relie') haptic('ok'); rafraichir(); };

  // ---------- voir un fichier sans quitter l'appli ----------
  const SE_VOIT=/\.(jpe?g|png|webp|gif|bmp|heic|heif|pdf|mp4|m4v|3gp|webm|mkv|mov|txt|csv|md|log|json|xml|ini|cfg|ya?ml|nc|cnc|gcode|tap|mpf|spf|iso|vcf|ics|dxf|srt|js|css|java|py|html?)$/i, SE_DESSINE=/\.(jpe?g|png|webp|gif|bmp|heic|heif|pdf|mp4|m4v|3gp|webm|mkv|mov)$/i;
  const peutVoir=n=>SE_VOIT.test(n)&&!!ftPont('ftpApercu');
  let jeton=0; const demandes={};
  const apercu=(nom,page,max)=>new Promise(ok=>{ const j=String(++jeton); demandes[j]=ok; ftpAppel('ftpApercu',JSON.stringify({nom:nom,page:page,max:max,jeton:j})); setTimeout(()=>{ if(demandes[j]){ delete demandes[j]; ok({}); } },20000); });
  window.__ftpApercu=r=>{ const f=demandes[r.jeton]; delete demandes[r.jeton]; if(f) f(r); };
  const vigne=x=>{ const m=MINI[x.nom+x.date]; return m?'<img class="ftmini" alt="" src="data:image/jpeg;base64,'+m+'">':'<span class="ftmini" aria-hidden="true">'+esc((/\.([^.]{1,4})$/.exec(x.nom)||['','···'])[1].toUpperCase())+'</span>'; };
  let vgs=false;
  function vignettes(f){ if(vgs||!ftPont('ftpApercu')) return; const x=f.slice(0,40).filter(y=>y.taille>=0&&SE_DESSINE.test(y.nom)&&!ATT[y.nom+y.date])[0]; if(!x) return;
    vgs=true; ATT[x.nom+x.date]=1; apercu(x.nom,0,160).then(r=>{ vgs=false; if(r.image) MINI[x.nom+x.date]=r.image; if(card.isConnected) rafraichir(); }); }
  function visu(nom){
    const N=(etat.fichiers||[]).map(x=>x.nom).filter(peutVoir), i=N.indexOf(nom), x=(etat.fichiers||[]).filter(y=>y.nom===nom)[0]||{taille:0}; document.querySelectorAll('.ftvoir').forEach(m=>m.remove());
    const m=el('<div class="hmodal ftvoir"><div class="ftvb" role="dialog" aria-modal="true" aria-label="'+esc(nom)+'"><header><span><b>'+esc(nom)+'</b><i>'+octets(x.taille)+'</i></span><button type="button" class="ftic" data-r="x" aria-label="Fermer">'+IC('<path d="M6 6l12 12M18 6 6 18"/>')+'</button></header><div class="ftvc" tabindex="0"><p>Aperçu en cours…</p></div><footer><button type="button" class="ftic" data-r="g" aria-label="Fichier précédent"'+(i>0?'':' disabled')+'>'+IC('<path d="M15 5l-7 7 7 7"/>')+'</button><button type="button" class="btn" data-r="p">Partager</button><button type="button" class="btn solid" data-r="o">Ouvrir…</button><button type="button" class="ftic" data-r="d" aria-label="Fichier suivant"'+(i>=0&&i<N.length-1?'':' disabled')+'>'+IC('<path d="M9 5l7 7-7 7"/>')+'</button></footer></div></div>'), z=m.querySelector('.ftvc');
    m.addEventListener('click',e=>{ if(e.target.tagName==='IMG'){ z.classList.toggle('gr'); return; } const b=e.target.closest('[data-r]'); if(!b) return; const q=b.dataset.r; if(q==='x') m.remove(); if(q==='g') visu(N[i-1]); if(q==='d') visu(N[i+1]); if(q==='p') ftpAppel('ftpPartager',nom); if(q==='o'&&!ftpAppel('ftpOuvrir',nom)) toast('Aucune application ne sait ouvrir ce fichier.'); });
    document.body.appendChild(m); z.focus();
    apercu(nom,0,1200).then(r=>{ if(!m.isConnected) return; z.textContent=''; const g=(b,k)=>{ const im=document.createElement('img'); im.alt=k?'Page '+k:nom; im.src='data:image/jpeg;base64,'+b; return im; };
      if(r.genre==='texte'){ const p=document.createElement('pre'); p.textContent=r.texte; z.appendChild(p); if(r.suite) z.appendChild(el('<p>Seul le début est affiché.</p>')); return; }
      if(!r.image){ z.appendChild(el('<p>Pas d\'aperçu possible : fichier protégé, abîmé ou d\'un type que ce téléphone ne sait pas montrer.</p>')); return; }
      const K=r.pages||1; z.classList.toggle('un',K<2); z.appendChild(g(r.image,K>1?1:0)); if(K>1) m.querySelector('header i').textContent=octets(x.taille)+' · '+K+' pages'; if(r.genre==='video') m.querySelector('header i').textContent=octets(x.taille)+' · une image de la vidéo';
      let k=1, enc=false; const suite=()=>{ if(enc||k>=K||!m.isConnected||z.scrollHeight-z.scrollTop>z.clientHeight*3) return; enc=true; apercu(nom,k,1200).then(q=>{ enc=false; k++; if(!q.image){ suite(); return; } const im=g(q.image,k); im.onload=suite; z.appendChild(im); }); }; z.onscroll=suite; setTimeout(suite,60); });
  }

  // Avant d'ouvrir : par quel réseau, et avec quelle protection
  const CONSEIL={ouvert:['Ce Wi-Fi est ouvert à tous : active la protection renforcée.',1],faible:['Ce Wi-Fi est mal protégé (WEP) : active la protection renforcée.',1],entreprise:['Réseau d\'entreprise, partagé avec d\'autres : la protection renforcée est conseillée.',1],protege:['Ce Wi-Fi a un mot de passe. Chez toi, la protection simple suffit.',0],inconnu:['Chez quelqu\'un, à l\'hôtel ou au café : active-la. Chez toi, la protection simple suffit.',0]};
  function poserChoix(actif,c){
    if(actif){ poser(zChoix,''); return; }
    const w=etat.wifi||{}, P=etat.ap||{}, d=c.reseau==='direct', k=conseil(c);
    poser(zChoix,'<div class="seg ftnet" role="group" aria-label="Par quel réseau"><button type="button" data-net="wifi" aria-pressed="'+!d+'">Le Wi-Fi d\'ici</button><button type="button" data-net="direct" aria-pressed="'+d+'">Wi-Fi direct</button></div>'+
      '<p class="note">'+(d?'Ce téléphone crée son propre Wi-Fi : pas besoin de box, ni du même réseau.':'Les deux appareils sont sur le même Wi-Fi.')+'</p>'+
      (d?'<label class="ftcase"><input type="checkbox" data-int'+(c.internet?' checked':'')+'> <span>Donner aussi Internet à l\'autre appareil</span></label>'+
        (c.internet?'<p class="note">Ce téléphone allume son point d\'accès : les fichiers et Internet passent par le même Wi-Fi. Tes données mobiles seront utilisées.</p>'+
            (P.possible&&!P.autorise?'<div class="ftwifi"><p><b>Une autorisation, une seule fois</b>Pour allumer le point d\'accès d\'ici, la Caisse a besoin de « Modifier les paramètres système ». Elle ne s\'en sert que pour ça. Sans elle, tu l\'allumes toi-même dans le réglage.</p><button type="button" class="btn" data-a="apAutoriser">Autoriser</button></div>':'')+
            (P.possible===false?'<p class="note">Sur cette version d\'Android, c\'est toi qui l\'allumes : le bouton t\'y mène, et la suite s\'affiche toute seule.</p>':'')+
            (!c.apNom?'':'<details class="sec ftsec"><summary>Point d\'accès : '+esc(c.apNom)+'</summary><div class="secb"><p class="note">Android ne les donne pas aux applis : recopie-les une fois depuis le réglage, ils sont gardés.</p>'+apChamps(c)+'<button type="button" class="btn" data-a="wifiReglage">Voir le réglage</button></div></details>')
          :'<p class="note">Avec la Caisse en face (« Rejoindre un autre téléphone »), l\'autre appareil garde son propre Internet. Avec un simple navigateur, il n\'en a pas pendant l\'échange.</p>')
        +(w.possible===false&&!c.internet?'<p class="ccwarn">Ce téléphone ne sait pas créer de Wi-Fi direct. Coche la case pour passer par son point d\'accès.</p>':''):'')+
      // la protection se règle à part ; elle ne revient ici que si ce réseau le demande
      (k[1]&&!c.renforce?'<p class="note ftalerte">⚠ '+esc(k[0])+'</p>'+prot(c):'<button type="button" class="ftligne" data-a="allerReg"><span>'+(c.renforce?'Protection renforcée':'Protection simple, par un code')+'</span><b>Changer</b></button>'));
  }
  // Qui est relié : accepter, déconnecter, bannir
  function poserApps(actif){
    const A=actif&&etat.acces, L=A?A.appareils||[]:[], att=L.filter(x=>x.etat==='attente'), ok=L.filter(x=>x.etat==='ok'), cle=att.map(x=>x.id).join();
    if(cle&&cle!==bruit){ haptic('long'); setTimeout(()=>zAtt.scrollIntoView({block:'center'}),30); } bruit=cle;
    poser(zAtt,att.map(x=>'<div class="ftdem"><p class="ftdemt"><b>'+esc(x.nom)+'</b> veut se relier</p>'+(A.renforce?'<div class="ftchif">'+esc(x.chiffres.replace(/(...)(...)/,'$1 $2'))+'</div><p class="note">Le même nombre s\'affiche en face ? S\'il est différent, refuse : un autre appareil essaie d\'entrer.</p>':'<p class="note">Adresse '+esc(x.ip)+'.</p>')+
      '<div class="ftacts"><button class="btn" type="button" data-ap="refuser" data-id="'+esc(x.id)+'">Refuser</button><button class="btn solid" type="button" data-ap="accepter" data-id="'+esc(x.id)+'">'+(A.renforce?'C\'est le même':'Accepter')+'</button></div></div>').join(''));
    poser(zApps,(ok.length?'<div class="ftrel"><h3>Appareils reliés</h3>'+ok.map(x=>'<div class="fttz"><button type="button" class="ftt" data-tl="'+esc(x.id)+'" aria-expanded="'+(plie===x.id)+'"><span class="fttx"><b>'+esc(x.nom)+'</b><i>'+(x.la?'Relié':'Page fermée')+(plie===x.id?' · '+esc(x.ip):'')+'</i></span><span class="ftplus" aria-hidden="true">'+(plie===x.id?'−':'+')+'</span></button>'+(plie===x.id?'<div class="ftta plat"><button class="btn" type="button" data-ap="deconnecter" data-id="'+esc(x.id)+'">Déconnecter</button><button class="btn" type="button" data-ap="bannir" data-id="'+esc(x.id)+'">Bannir</button></div>':'')+'</div>').join('')+'</div>':''));
  }

  function rendreLocalSend(actif){
    const l=etat&&etat.ls;
    const d=l&&l.demande;
    zDem.hidden=!d;
    if(!d) demVue=null;
    else if(demVue!==d.session){
      demVue=d.session;
      const f=d.fichiers||[];
      zDem.innerHTML='<p class="ftdemt"><b>'+esc(d.alias)+'</b> veut t\'envoyer '+f.length+' fichier'+(f.length>1?'s':'')+' ('+octets(d.total)+')</p>'+
        '<ul class="ftdeml">'+f.slice(0,5).map(function(x){ return '<li>'+esc(x.nom)+' <i>'+octets(x.taille)+'</i></li>'; }).join('')+
        (f.length>5?'<li>… et '+(f.length-5)+' autre'+(f.length-5>1?'s':'')+'</li>':'')+'</ul>'+
        '<div class="ftacts"><button class="btn" type="button" data-dem="0">Refuser</button>'+
        '<button class="btn solid" type="button" data-dem="1">Accepter</button></div>'+
        '<p class="note">Envoi LocalSend depuis '+esc(d.ip)+'. Sans réponse, il est refusé au bout de deux minutes.</p>';
      haptic();
    }
    const voir=!!(actif&&l&&l.active);
    zLs.hidden=!voir;
    if(!voir) return;
    zLsQui.textContent=l.actif?('Ce téléphone apparaît sous le nom « '+l.alias+' » dans LocalSend.'):'LocalSend démarre… (la première fois, la clé de sécurité se crée : quelques secondes).';
    const a=l.appareils||[];
    const sel=Object.keys(coches).filter(function(k){ return coches[k]; }).length;
    zLsListe.innerHTML=a.length?a.map(function(x){
      const genre={mobile:'Téléphone',desktop:'Ordinateur',web:'Navigateur',headless:'Serveur',server:'Serveur'}[x.type]||'Appareil';
      return '<div class="ftf"><span class="ftfn">'+esc(x.alias)+'<i>'+esc(genre+(x.modele?' · '+x.modele:'')+' · '+x.ip)+'</i></span>'+
        '<span class="ftfa"><button class="btn solid" type="button" data-ls="'+esc(x.empreinte)+'"'+(sel?'':' disabled')+'>'+
        (sel?'Envoyer '+sel+' fichier'+(sel>1?'s':''):'Coche des fichiers')+'</button></span></div>';
    }).join(''):'<p class="hint" style="margin:0">Aucun appareil pour l\'instant. Ouvre LocalSend sur l\'ordinateur ou l\'autre téléphone (même Wi-Fi), puis touche « Rechercher ».</p>';
  }

  card.addEventListener('click',function(e){
    if(e.target.closest('#ftGo')){
      if(!dispo) return;
      const cfg=lireReglages(); if(cfg.ftp&&cfg.motDePasse.length<6){ cfg.motDePasse=ftpAppel('ftpMotDePasse')||''; card.querySelector('#ftPass').value=cfg.motDePasse; ftGarde({motDePasse:cfg.motDePasse}); }
      if(cfg.reseau==='direct'&&!cfg.internet) ftpAppel('ftpWifi','ouvrir');
      const pa=(ftpJson('ftpEtat')||{}).ap||{}; if(cfg.reseau==='direct'&&cfg.internet&&pa.possible&&pa.autorise&&pa.etat!=='ouvert') ftpAppel('ftpWifi','apOuvrir');
      const r=ftpJson('ftpDemarrer',JSON.stringify(cfg));
      if(r&&r.ok===false) toast(r.erreur||'Le partage n\'a pas pu s\'ouvrir.'); else haptic();
      rafraichir(); return;
    }
    const nt=e.target.closest('[data-net]'); if(nt){ ftGarde({reseau:nt.dataset.net}); rafraichir(); return; }
    const fo=e.target.closest('[data-fto]'); if(fo){ onglet(fo.dataset.fto,true); return; }
    const tf=e.target.closest('[data-tf]'); if(tf){ filtre=tf.dataset.tf; rafraichir(); return; }
    const tl=e.target.closest('[data-tl]'); if(tl){ plie=plie===tl.dataset.tl?'':tl.dataset.tl; haptic('key'); rafraichir(); return; }
    const et=e.target.closest('[data-et]'); if(et){ etape=et.dataset.et; rafraichir(); return; }
    const ap=e.target.closest('[data-ap]'); if(ap){ const q=ap.dataset.ap;
      if(q==='bannir'&&ap.dataset.sur!=='1'){ ap.dataset.sur='1'; ap.classList.add('ftsur'); ap.textContent='Bannir ?'; setTimeout(()=>{ if(ap.isConnected){ ap.dataset.sur=''; ap.classList.remove('ftsur'); ap.textContent='Bannir'; } },3500); return; }
      ftpAppel('ftpAppareil',JSON.stringify({id:ap.dataset.id,quoi:q})); haptic(q==='accepter'?'ok':'key'); toast({accepter:'Appareil accepté.',refuser:'Appareil refusé.',deconnecter:'Déconnecté. Il peut revenir avec le code.',bannir:'Banni jusqu\'à la fin du partage. Le code a changé.'}[q]); setTimeout(rafraichir,60); return; }
    const dm=e.target.closest('[data-dem]');
    if(dm){
      const d=etat&&etat.ls&&etat.ls.demande; if(!d) return;
      ftpAppel2('lsRepondre',d.session,dm.dataset.dem==='1');
      toast(dm.dataset.dem==='1'?'Réception acceptée.':'Envoi refusé.');
      zDem.hidden=true; setTimeout(rafraichir,400); return;
    }
    const ls=e.target.closest('[data-ls]');
    if(ls){
      const noms=Object.keys(coches).filter(function(k){ return coches[k]; });
      if(!noms.length){ toast('Coche d\'abord les fichiers à envoyer.'); return; }
      zLsMsg.textContent='Préparation de l\'envoi…'; zLsMsg.className='ftmsg';
      ftpAppel('lsEnvoyer',JSON.stringify({empreinte:ls.dataset.ls,fichiers:noms,pin:card.querySelector('#ftLsPinD').value.trim()}));
      return;
    }
    const a=e.target.closest('[data-a]');
    if(a){
      const q=a.dataset.a;
      if(q==='lsChercher'){ zLsMsg.textContent='Recherche des appareils LocalSend…'; zLsMsg.className='ftmsg'; ftpAppel('lsRechercher'); }
      if(q==='lsAjouter'){ const ip=card.querySelector('#ftLsIp').value.trim();
        if(!/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)){ toast('Donne une adresse du genre 192.168.1.30.'); return; }
        zLsMsg.textContent='Connexion à '+ip+'…'; zLsMsg.className='ftmsg'; ftpAppel('lsAjouter',ip); }
      if(q==='voirTr') onglet('tr',true);
      if(q==='allerPart') onglet('part',true);
      if(q==='allerReg') onglet('reg',true);
      if(q==='oublier'){ ftpAppel('ftpOublier',a.dataset.id); plie=''; rafraichir(); }
      if(q==='oublierTout'){ if(a.dataset.sur!=='1'){ a.dataset.sur='1'; a.textContent='Effacer la liste ? Les fichiers restent.'; setTimeout(()=>{ if(a.isConnected){ a.dataset.sur=''; a.textContent='Effacer la liste'; } },3500); return; } ftpAppel('ftpOublier',''); toast('Liste effacée. Les fichiers sont toujours là.'); rafraichir(); }
      if(q==='qr'){ qr=!qr; etape=''; rafraichir(); }
      if(q==='renforce'){ ftGarde({renforce:!ftReglages().renforce}); haptic('key'); rafraichir(); }
      if(q==='wifiOuvrir'){ ftpAppel('ftpWifi','ouvrir'); setTimeout(rafraichir,300); }
      if(q==='wifiReglage') ftpAppel('ftpWifi','reglage');
      if(q==='apAutoriser') ftpAppel('ftpWifi','apAutoriser');
      if(q==='apOuvrir'){ ftpAppel('ftpWifi','apOuvrir'); setTimeout(rafraichir,200); }
      if(q==='apSur'){ apSur=true; rafraichir(); }
      if(q==='apNoms'){ if(document.activeElement) document.activeElement.blur(); const m=apTape||{apNom:'',apMdp:ftReglages().apMdp}; if(!m.apNom||(m.apMdp||'').length<8){ toast('Il faut le nom, et un mot de passe d\'au moins 8 caractères.'); return; } ftGarde(m); apTape=null; rafraichir(); }
      if(q==='apOublier'){ ftGarde({apNom:''}); rafraichir(); }
      if(q==='rejoindre') rejoindre();
      if(q==='rjPage'&&rj){ ftpAppel('ftpRejoindre',JSON.stringify({ssid:'',motDePasse:'',url:rj.url})); rj=null; rafraichir(); }
      if(q==='associer'){ if(typeof ftLireCode!=='function'){ toast('La lecture de code n\'est pas installée ici.'); return; }
        ftLireCode('Vise le code affiché sur l\'ordinateur.').then(t=>{ if(!t) return; if(ftpAppel('ftpAssocier',t)){ haptic('ok'); toast('Code lu. Compare les 6 chiffres.'); setTimeout(rafraichir,1800); } else toast('Ce n\'est pas le code d\'une page de partage.'); }); }
      if(q==='fermer'){ ftpAppel('ftpArreter'); toast('Partage arrêté.'); setTimeout(rafraichir,60); }
      if(q==='copier'){ const u=ftUrl(etat); if(u) clipCopy(u); }
      if(q==='ajouter'){ if(dispo) ftpAppel('ftpAjouter'); else toast('Disponible seulement dans l\'application Android.'); }
      if(q==='tester'){ lancerClient('ftpcLister'); }
      if(q==='diag'){ diagnostic(); }
      if(q==='envoyer'){
        const noms=Object.keys(coches).filter(function(k){ return coches[k]; });
        if(!noms.length){ toast('Coche d\'abord les fichiers à envoyer.'); return; }
        lancerClient('ftpcEnvoyer',noms);
      }
      return;
    }
    const f=e.target.closest('[data-f]');
    if(f){
      const nom=f.dataset.n;
      if(f.dataset.f==='ouvrir'&&peutVoir(nom)) visu(nom); else if(f.dataset.f==='ouvrir'&&!ftpAppel('ftpOuvrir',nom)) toast('Aucune application ne sait ouvrir ce fichier.');
      if(f.dataset.f==='partager') ftpAppel('ftpPartager',nom);
      if(f.dataset.f==='suppr'){ if(f.dataset.sur!=='1'){ f.dataset.sur='1'; f.classList.add('sur'); f.textContent='Supprimer ?'; setTimeout(()=>{ if(f.isConnected){ f.dataset.sur=''; f.classList.remove('sur'); f.innerHTML=IC_SUP; } },3500); return; }
        if(ftpAppel('ftpSupprimer',nom)){ delete coches[nom]; toast('Supprimé.'); rafraichir(); } }
    }
  });
  card.addEventListener('change',function(e){
    const c=e.target.closest('[data-ck]'); if(c){ coches[c.dataset.ck]=c.checked; rendreLocalSend(!!(etat&&etat.actif)); return; }
    if(e.target.hasAttribute('data-int')){ ftGarde({internet:e.target.checked}); rafraichir(); return; }
    if(e.target.id==='ftFtp'){ card.querySelector('#ftFtpZ').hidden=!e.target.checked; const p=card.querySelector('#ftPass'); if(e.target.checked&&p.value.length<6) p.value=ftpAppel('ftpMotDePasse')||p.value; }
    if(e.target.closest('#ftReg')) lireReglages();
  });
  card.addEventListener('input',function(e){
    if(e.target.id==='ftApN'||e.target.id==='ftApM'){ if(zEtat.contains(e.target)) apTape={apNom:card.querySelector('#ftApN').value.trim(),apMdp:card.querySelector('#ftApM').value.trim()}; else ftGarde({apNom:card.querySelector('#ftApN').value,apMdp:card.querySelector('#ftApM').value}); return; }
    if(e.target.closest('#ftReg .ccin')) lireReglages();
    if(e.target.closest('.ftvue[data-md="env"] .ccin')) lireClient();
  });

  // Vérification point par point : on dit ce qui manque, pas « ça ne marche pas ».
  function diagnostic(){
    const z=card.querySelector('#ftCheck'); if(!z) return;
    const e=dispo?ftpJson('ftpEtat'):null, c=ftReglages(), L=[];
    const ok=function(t,d){ L.push([true,t,d]); }, ko=function(t,d){ L.push([false,t,d]); };
    if(!dispo) ko('Pont avec Android','Cet écran tourne dans un navigateur : aucun partage réseau n\'est possible. Installe l\'application.');
    else ok('Pont avec Android','L\'application répond.');
    if(dispo){
      if(!e) ko('Réponse du service','L\'application répond au pont mais pas au service de partage. Ferme et rouvre l\'application.');
      else {
        ok('Réponse du service','État lu correctement.');
        (e.manque||[]).forEach(function(m){ ko('Installation de l\'application',m); });
        if(e.manque&&!e.manque.length) ok('Installation de l\'application','Manifeste et permissions en place.');
        if(e.erreur) ko('Dernière erreur',e.erreur);
        const ad=e.adresses||[];
        if(!ad.length) ko('Adresse sur le réseau','Aucune adresse IPv4 : le téléphone n\'est pas sur un Wi-Fi, ou il est en partage de connexion. Connecte-le au même réseau que l\'autre appareil.');
        else ok('Adresse sur le réseau',ad.join(' · '));
        if(e.actif){
          ok('Partage ouvert',(ad[0]||'…')+':'+e.portWeb+(e.port?' · FTP sur le port '+e.port:' · FTP fermé'));
        } else ko('Partage ouvert','Le partage est fermé. Touche « Ouvrir le partage ».');
        if(e.ls&&e.ls.active&&e.actif){
          if(e.ls.actif) ok('LocalSend','Visible sous le nom « '+e.ls.alias+' » · '+(e.ls.appareils||[]).length+' appareil(s) vu(s).');
          else ko('LocalSend','Pas démarré. Le journal dit pourquoi (souvent : l\'appli LocalSend est ouverte sur ce même téléphone et occupe le port 53317).');
        }
        if(e.dossier) ok('Dossier partagé',e.dossier); else ko('Dossier partagé','Aucun dossier : l\'application n\'a pas pu créer son dossier de transfert.');
        if(e.ecriture!=null) c.ecriture=e.ecriture;   // l'état réel du serveur prime sur les réglages
        if(c.ecriture) ok('Dépôt autorisé','L\'autre appareil peut déposer des fichiers.');
        else ko('Dépôt autorisé','Le partage est en lecture seule : personne ne peut t\'envoyer de fichier. Coche l\'option dans les réglages.');
        // le téléphone se connecte à lui-même, comme l'appareil d'en face
        const t=e.actif?ftpJson('ftpTester'):null;
        if(t&&t.length){
          t.forEach(function(x){ (x[0]?ok:ko)(x[1],x[2]); });
          if(t.every(function(x){ return x[0]; })) ok('Si l\'autre appareil n\'y arrive pas','Le téléphone se joint lui-même : le code est hors de cause. Vérifie que les deux sont sur le même Wi-Fi (pas un réseau « invité ») et que la box n\'isole pas ses clients Wi-Fi.');
        }
      }
    }
    z.innerHTML=L.map(function(l){ return '<div class="ftck'+(l[0]?' ok':' ko')+'"><span>'+(l[0]?'✓':'✗')+'</span><div><b>'+esc(l[1])+'</b><i>'+esc(l[2])+'</i></div></div>'; }).join('');
  }

  function lancerClient(quoi,noms){
    if(!dispo){ toast('Disponible seulement dans l\'application Android.'); return; }
    const k=lireClient();
    if(!k.hote){ toast('Indique l\'adresse du serveur.'); return; }
    zMsg.textContent=quoi==='ftpcEnvoyer'?'Envoi en cours…':'Connexion…';
    zMsg.className='ftmsg';
    const q=Object.assign({},k); if(noms) q.fichiers=noms;
    ftpAppel(quoi,JSON.stringify(q));
  }
  // réponses du mode « Envoyer » (le réseau prend du temps : la passerelle rappelle la page)
  window.__ftpc=function(r){
    if(!card.isConnected) return;
    if(r.ok===false){ zMsg.textContent='Échec : '+r.erreur; zMsg.className='ftmsg err'; return; }
    if(r.action==='liste'){
      zMsg.textContent='Connecté. Dossier distant : '+r.dossier; zMsg.className='ftmsg ok';
      const e=r.entrees||[];
      zDist.innerHTML='<p class="mh">Contenu du serveur</p>'+(e.length?e.map(function(x){
        return '<div class="ftf"><span class="ftfn">'+(x.dossier?'<b>[dossier]</b> ':'')+esc(x.nom)+
          '<i>'+(x.dossier?'':octets(x.taille))+'</i></span></div>'; }).join(''):'<p class="hint" style="margin:0">Dossier vide.</p>');
    }
    if(r.action==='progres'){ zMsg.textContent='Envoi de '+r.nom+' ('+(r.fait+1)+' sur '+r.total+')…'; zMsg.className='ftmsg'; }
    if(r.action==='fini'){ zMsg.textContent=r.fait+' fichier'+(r.fait>1?'s':'')+' envoyé'+(r.fait>1?'s':'')+'.'; zMsg.className='ftmsg ok'; }
  };
  // réponses LocalSend (l'autre appareil doit accepter : ça peut prendre du temps)
  window.__ls=function(r){
    if(!card.isConnected) return;
    if(r.ok===false){
      zLsMsg.textContent=r.code===401?(r.erreur+' Saisis-le dans « Appareil introuvable ou protégé par un code ».'):r.erreur;
      zLsMsg.className='ftmsg err'; return; }
    if(r.action==='attente'){ zLsMsg.textContent='En attente de l\'accord de '+r.alias+'…'; zLsMsg.className='ftmsg'; }
    if(r.action==='progres'){ zLsMsg.textContent='Envoi de '+r.nom+' ('+(r.fait+1)+' sur '+r.total+')…'; zLsMsg.className='ftmsg'; }
    if(r.action==='fini'){ zLsMsg.textContent=r.fait+' fichier'+(r.fait>1?'s':'')+' envoyé'+(r.fait>1?'s':'')+' à '+r.alias+'.'; zLsMsg.className='ftmsg ok'; rafraichir(); }
    if(r.action==='recherche'){ zLsMsg.textContent=r.trouves?(r.trouves+' appareil'+(r.trouves>1?'s':'')+' LocalSend visible'+(r.trouves>1?'s':'')+'.'):'Aucun appareil LocalSend trouvé. Vérifie que LocalSend est ouvert en face, sur le même Wi-Fi.'; zLsMsg.className='ftmsg'+(r.trouves?' ok':' err'); rafraichir(); }
    if(r.action==='ajoute'){ zLsMsg.textContent=r.alias+' ajouté.'; zLsMsg.className='ftmsg ok'; rafraichir(); }
  };
  window.__ftpAjout=function(k){
    if(!card.isConnected) return;
    toast(k>0?(k+' fichier'+(k>1?'s':'')+' ajouté'+(k>1?'s':'')+'.'):(k===0?'Aucun fichier ajouté.':'Sélection impossible.'));
    rafraichir();
  };

  { const E=ftpJson('ftpEtat'), T=E&&E.transferts||[]; onglet(FT_ONG||(T.some(x=>x.etat==='cours')?'tr':'part')); }
  // pendant que l'écran est ouvert, on suit le partage ; de plus près quand un fichier passe
  (function suivre(){ setTimeout(()=>{ if(!card.isConnected) return; if(dispo&&document.visibilityState!=='hidden') rafraichir(); suivre(); },etat&&(etat.transferts||[]).some(x=>x.etat==='cours')?700:2500); })();
}
