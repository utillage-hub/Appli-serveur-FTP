"""Page de partage essayée dans un vrai navigateur contre le vrai serveur, puis les attaques rejouées.
   python3 tests/securite.py <dossier des classes compilées>   (playwright, opencv, zxing-cpp)"""
import subprocess, sys, os, time, re, tempfile, hashlib, http.client, socket, json, threading
from playwright.sync_api import sync_playwright
C = sys.argv[1]; ko = []
def v(c, t): print('  ok  ' if c else '  ÉCHEC', t); c or ko.append(t)
class S:
    def __init__(s, *a):
        s.d = tempfile.mkdtemp(); s.p = subprocess.Popen(['java', '-Dfile.encoding=UTF-8', '-cp', C, 'fr.utillage.transfert.ServeurWeb', s.d, '0', *a], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True); s.l = []; s.r = threading.Condition()
        threading.Thread(target=s.lit, daemon=True).start(); m = s.att('PRET').split(); s.port, s.secret, s.code = int(m[1]), m[2], m[3] if len(m) > 3 else ''; s.u = 'http://127.0.0.1:%d/' % s.port
    def lit(s):
        for x in s.p.stdout:
            with s.r: s.l.append(x.strip()); s.r.notify_all()
    def att(s, t, d=10):
        f = time.time() + d
        with s.r:
            while time.time() < f:
                for x in s.l:
                    if x.startswith(t): s.l.remove(x); return x
                s.r.wait(.2)
        raise Exception('rien : ' + t)
    def dis(s, c, t): s.p.stdin.write(c + '\n'); s.p.stdin.flush(); return s.att(t)
    def app(s): return [x.split(',') for x in s.dis('liste', 'APPAREILS').split()[1:]]
def http_(p, m, ch, corps=None, h={}):
    c = http.client.HTTPConnection('127.0.0.1', p, timeout=5)
    try: c.request(m, ch, corps, h); r = c.getresponse(); return r.status, r.read(), dict(r.getheaders())
    except Exception as e: return 0, repr(e).encode(), {}
def espion(cible):     # relais qui note tout ce qui passe, comme quelqu'un sur le même Wi-Fi
    q = socket.socket(); q.bind(('127.0.0.1', 0)); q.listen(50); vu = bytearray()
    def tuyau(a, b):
        try:
            while True:
                x = a.recv(65536)
                if not x: break
                vu.extend(x); b.sendall(x)
        except OSError: pass
        try: b.shutdown(socket.SHUT_WR)
        except OSError: pass
    def boucle():
        while True:
            a, _ = q.accept(); b = socket.create_connection(('127.0.0.1', cible)); threading.Thread(target=tuyau, args=(a, b), daemon=True).start(); threading.Thread(target=tuyau, args=(b, a), daemon=True).start()
    threading.Thread(target=boucle, daemon=True).start(); return q.getsockname()[1], vu
def jusqua(g, js, ms=8000):     # la page interdit l'évaluation de texte : on interroge de l'extérieur
    f = time.time() + ms / 1000
    while time.time() < f:
        if g.evaluate(js): return
        time.sleep(.1)
    raise Exception('jamais vrai : ' + js)
gros = os.urandom(3 * 1024 * 1024 + 777); tmp = tempfile.mkdtemp(); open(tmp + '/plan été.bin', 'wb').write(gros); open(tmp + '/vide.txt', 'w').close()
with sync_playwright() as p:
    b = p.chromium.launch(executable_path='/usr/bin/google-chrome', args=['--no-sandbox'])
    def page(**k):
        c = b.new_context(accept_downloads=True, **k); g = c.new_page(); g.err = []; g.on('pageerror', lambda e: g.err.append(str(e))); g.on('console', lambda m: m.type == 'error' and g.err.append(m.text)); return g
    print('Partage simple'); s = S(); open(s.d + '/devis "2".txt', 'w').write('contenu prive')
    g = page(); g.goto(s.u); g.wait_for_selector('#sCode:not([hidden])'); v('devis' not in g.content(), 'sans code : la page ne montre aucun fichier')
    g.fill('#code', '%06d' % ((int(s.code) + 1) % 1000000)); g.click('#fc button'); jusqua(g, "document.getElementById('er').textContent!==''"); v('bon code' in g.inner_text('#er'), 'mauvais code refusé')
    g.fill('#code', s.code[:3] + ' ' + s.code[3:]); g.click('#fc button'); g.wait_for_selector('#sOk:not([hidden])'); g.wait_for_selector('#l button'); v(True, 'code à 6 chiffres : on entre')
    with g.expect_download() as x: g.click('#l .dl')
    v(open(x.value.path()).read() == 'contenu prive' and x.value.suggested_filename.startswith('devis'), 'téléchargement par lien signé')
    g.set_input_files('#f', [tmp + '/plan été.bin', tmp + '/vide.txt']); jusqua(g, "document.querySelectorAll('#l li').length===3", 15000); v(open(s.d + '/plan été.bin', 'rb').read() == gros and os.path.exists(s.d + '/vide.txt'), 'dépôt de 3 Mo par morceaux, intact, accent gardé')
    g.reload(); g.wait_for_selector('#sOk:not([hidden])'); v(True, 'page rechargée : toujours entré')
    h = page(); h.goto(s.u + '#p=' + s.secret); h.wait_for_selector('#sOk:not([hidden])'); v(s.secret not in h.url, 'code QR : entrée directe, secret retiré de l\'adresse')
    v(len(s.app()) == 2, 'le téléphone voit 2 appareils'); i = s.app()[1][0]; s.dis('bannir ' + i, 'FAIT'); time.sleep(3); v('coupé' in h.inner_text('#e') or 'répond pas' in h.inner_text('#e') or 'arrêté' in h.inner_text('#e'), 'appareil banni : coupé tout de suite'); v(not g.err or all('ERR' in e or '401' in e or 'Failed' in e for e in g.err + h.err), 'aucune erreur dans la page ' + str([e for e in g.err + h.err if not ('ERR' in e or '401' in e or 'Failed' in e)][:2]))
    v(http_(s.port, 'GET', '/')[0] == 0, 'son adresse ne reçoit plus rien'); s.p.kill()
    print('Voir avant de télécharger'); from PIL import Image
    def remplir(x):
        Image.new('RGB', (3000, 2000), (207, 15, 60)).save(x.d + '/photo.jpg'); open(x.d + '/plan.pdf', 'w').write('x'); open(x.d + '/protege.pdf', 'w').write('x'); open(x.d + '/notes.txt', 'w').write('MOTIF-NOTE été\n' * 3000); open(x.d + '/faux.txt', 'wb').write(b'a\0b')
    vues = "document.querySelectorAll('#vC img').length"
    s = S(); remplir(s); g = page(viewport={'width': 360, 'height': 740}); g.goto(s.u + '#p=' + s.secret); g.wait_for_selector('#l button'); jusqua(g, "document.querySelectorAll('#l img').length===2"); v(True, 'vignettes de la photo et du PDF')
    g.click('text=photo.jpg'); jusqua(g, vues + '===1'); v(g.evaluate("(function(){var i=document.querySelector('#vC img');return Math.max(i.naturalWidth,i.naturalHeight)})()") <= 1800, 'photo réduite avant l\'envoi'); g.screenshot(path=tmp + '/vue-photo.png')
    v(g.evaluate("document.documentElement.scrollWidth<=innerWidth"), 'rien ne déborde à 360 px')
    with g.expect_download() as x: g.click('#vDl')
    v(open(x.value.path(), 'rb').read() == open(s.d + '/photo.jpg', 'rb').read(), 'puis téléchargement du vrai fichier'); g.go_back(); jusqua(g, "document.getElementById('vue').hidden"); v(not g.is_hidden('#l'), 'le bouton retour ferme l\'aperçu, pas la page')
    g.click('text=plan.pdf'); jusqua(g, vues + '>=1'); time.sleep(.8); n = g.evaluate(vues); g.evaluate("(function(){var c=document.getElementById('vC');c.scrollTop=c.scrollHeight})()"); jusqua(g, vues + '===5'); v(n < 5 and '5 pages' in g.inner_text('#vS'), 'PDF : pages chargées au fil du défilement (%d puis 5)' % n); g.screenshot(path=tmp + '/vue-pdf.png'); g.keyboard.press('Escape'); jusqua(g, "document.getElementById('vue').hidden")
    g.click('text=protege.pdf'); jusqua(g, "/Pas d'aperçu/.test(document.getElementById('vC').textContent)"); g.click('#vX'); g.click('text=faux.txt'); jusqua(g, "/Pas d'aperçu/.test(document.getElementById('vC').textContent)"); g.click('#vX'); v(True, 'PDF protégé et faux texte : dit simplement')
    g.click('text=notes.txt'); jusqua(g, "!!document.querySelector('#vC pre')"); v('MOTIF-NOTE été' in g.inner_text('#vC pre') and 'Seul le début' in g.inner_text('#vC'), 'texte : le début, accents compris'); g.click('#vD' if g.is_enabled('#vD') else '#vG'); jusqua(g, "document.getElementById('vT').textContent!=='notes.txt'"); g.keyboard.press('Escape')
    r = json.loads(json.dumps(g.evaluate("performance.getEntriesByType('resource').map(function(e){return e.name}).filter(function(n){return n.indexOf('/v/')>0})"))); v(http_(s.port, 'GET', '/v/' + r[0].split('/v/')[1])[0] == 401 and http_(s.port, 'GET', '/v/..%2f..%2fetc%2fpasswd')[0] == 401, 'aperçu refusé sans être entré'); v(not [x for x in g.err if '401' not in x and '404' not in x], 'aucune erreur dans la page : %s' % g.err[:2]); s.p.kill()
    s = S('renforce'); remplir(s); pe, vu = espion(s.port); g = page(viewport={'width': 390, 'height': 800})
    g.add_init_script("window.__R={n:'',b:'',ok:null};window.CAISSE={debut:function(n){__R.n=n;return true},morceau:function(b){__R.b+=atob(b);return true},fin:function(k){__R.ok=k}}")
    g.goto('http://127.0.0.1:%d/#p=%s' % (pe, s.secret)); g.wait_for_selector('#sAtt:not([hidden])'); a = s.app()[0]; s.dis('oui ' + a[0], 'FAIT'); g.wait_for_selector('#l button'); g.click('text=photo.jpg'); jusqua(g, vues + '===1'); g.click('#vX'); g.click('text=notes.txt'); jusqua(g, "!!document.querySelector('#vC pre')"); v(b'JFIF' not in vu and b'MOTIF-NOTE' not in vu and b'photo.jpg' not in vu, 'renforcé : l\'aperçu aussi est chiffré')
    g.click('#vDl'); jusqua(g, '__R.ok===true'); v(g.evaluate('__R.b').encode('latin1') == open(s.d + '/notes.txt', 'rb').read() and g.evaluate('__R.n') == 'notes.txt', 'ouverte dans la Caisse : le fichier s\'écrit au fil de l\'eau, intact'); s.p.kill()
    print('Attaques'); s = S(); open(s.d + '/devis.txt', 'w').write('contenu prive')
    st = lambda *a, **k: http_(s.port, *a, **k)[0]
    v(st('GET', '/liste') == 401 and st('GET', '/f/devis.txt') == 401 and st('GET', '/f/..%2f..%2fetc%2fpasswd') == 401 and st('GET', '/liste.json') == 401, 'liste et fichiers refusés sans entrer')
    v(st('POST', '/envoi', b'--X\r\nContent-Disposition: form-data; name="f"; filename="a.apk"\r\n\r\nz\r\n--X--\r\n', {'Content-Type': 'multipart/form-data; boundary=X'}) == 401 and os.listdir(s.d) == ['devis.txt'], 'dépôt depuis un autre site : refusé')
    v(st('GET', '/', h={'Host': 'site-piege.example'}) == 403, 'faux nom de site (rebinding) : refusé'); e = http_(s.port, 'GET', '/')[2]; v("frame-ancestors 'none'" in e['Content-Security-Policy'] and e['X-Content-Type-Options'] == 'nosniff', 'en-têtes de protection présents')
    r = [json.loads(http_(s.port, 'POST', '/entrer', json.dumps({'i': 'A' * 16, 'm': 'c', 'p': 'x' * 43}))[1])['etat'] for _ in range(7)]; v(r[:5] == ['code'] * 5 and r[5:] == ['bloque'] * 2, 'codes essayés à la chaîne : bloqué au 5e'); s.p.kill()
    s = S(); L = [socket.create_connection(('127.0.0.1', s.port)) for _ in range(40)]; time.sleep(.4); n = 0
    for x in L:
        x.settimeout(.05)
        try: n += x.recv(1) != b''
        except socket.timeout: n += 1
        except OSError: pass
    v(n <= 12, 'connexions en rafale : %d gardées sur 40' % n); [x.close() for x in L]; time.sleep(.3)
    pe, vu = espion(s.port); g = page(); g.goto('http://127.0.0.1:%d/#p=%s' % (pe, s.secret)); g.wait_for_selector('#sOk:not([hidden])'); time.sleep(2.5); m = re.findall(rb'GET /liste HTTP.*?\r\n\r\n', bytes(vu), re.S)[-1].decode(); H = {k: x for k, x in re.findall(r'(X-[INS]): (\S+)', m, re.I)}
    v(s.secret.encode() not in vu, 'le secret du QR ne passe jamais sur le réseau'); v(st('GET', '/liste', h=H) == 401, 'demande espionnée puis rejouée : refusée')
    g.set_input_files('#f', tmp + '/plan été.bin'); g.wait_for_selector('#l button'); s2 = s.dis('fin', 'ARRETE'); v(st('GET', '/') == 0 and not [x for x in os.listdir(s.d) if 'partiel' in x], 'arrêt : plus rien ne répond, aucun fichier incomplet'); s.p.kill()
    print('Protection renforcée'); s = S('renforce'); open(s.d + '/secret-atelier.txt', 'w').write('MOTIF-RECONNAISSABLE'); pe, vu = espion(s.port)
    g = page(viewport={'width': 390, 'height': 800}); g.goto('http://127.0.0.1:%d/#p=%s' % (pe, s.secret)); g.wait_for_selector('#sAtt:not([hidden])'); jusqua(g, "document.getElementById('ch').textContent!==''"); a = s.app()[0]
    v(a[1] == 'attente' and g.inner_text('#ch').replace(' ', '') == a[2], 'les 6 chiffres sont les mêmes des deux côtés (%s)' % a[2]); v('secret-atelier' not in g.content(), 'rien n\'est montré avant l\'accord'); g.screenshot(path=tmp + '/chiffres.png')
    s.dis('oui ' + a[0], 'FAIT'); g.wait_for_selector('#l button')
    with g.expect_download() as x: g.click('#l .dl')
    v(open(x.value.path()).read() == 'MOTIF-RECONNAISSABLE' and x.value.suggested_filename == 'secret-atelier.txt', 'fichier déchiffré intact')
    g.set_input_files('#f', tmp + '/plan été.bin'); jusqua(g, "document.querySelectorAll('#l li').length===2", 30000); v(open(s.d + '/plan été.bin', 'rb').read() == gros, 'dépôt chiffré de 3 Mo intact')
    with g.expect_download() as x: g.click('#l li:first-child .dl')
    v(hashlib.sha256(open(x.value.path(), 'rb').read()).digest() == hashlib.sha256(gros).digest(), '3 Mo récupérés chiffrés, intacts'); v(b'secret-atelier' not in vu and b'MOTIF' not in vu and gros[1000:1040] not in vu and 'plan'.encode() + b' ' not in vu, 'l\'espion ne voit ni noms ni contenus')
    h = page(); h.goto(s.u + '#p=' + s.secret); h.wait_for_selector('#sQr:not([hidden])'); v(True, 'un code QR déjà utilisé ne ressert pas')
    h.locator('#qr').screenshot(path=tmp + '/qr.png'); import cv2, zxingcpp; t = zxingcpp.read_barcodes(cv2.imread(tmp + '/qr.png'))[0].text; v(s.dis('associer ' + t, 'ASSOCIE').endswith('true'), 'ordinateur sans appareil photo : le téléphone lit son code')
    h.wait_for_selector('#sAtt:not([hidden])', timeout=8000); jusqua(h, "document.getElementById('ch').textContent!==''"); a = s.app()[1]; v(h.inner_text('#ch').replace(' ', '') == a[2] and a[1] == 'attente', 'et les chiffres concordent (%s)' % a[2])
    v(json.loads(http_(s.port, 'POST', '/entrer', json.dumps({'i': 'B' * 16, 'm': 'c', 'p': 'x' * 43}))[1])['etat'] == 'scan', 'le code à taper ne marche pas en mode renforcé'); s.p.kill(); b.close()
print('captures', tmp); print('Défauts :', ko); sys.exit(1 if ko else 0)
