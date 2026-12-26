#!/usr/bin/env python3
"""Fabrique java/…/PagePartage.java à partir de web/page/ (page, chiffrement tweetnacl, code QR). À relancer après tout changement."""
import os, re
R = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'); lire = lambda f: open(os.path.join(R, 'web/page', f), encoding='utf-8').read()
p = lire('partage.html')
for k, f in (('NACL', 'nacl-fast.min.js'), ('QRCODE', 'qrcode.js'), ('APPLI', 'partage.js')):
    j = lire(f)
    if f == 'qrcode.js': j = re.sub(r'(?m)^\s*//.*\n', '', j)
    assert '</script' not in j, f
    p = p.replace('/*' + k + '*/', j)
def java(t):
    return '"' + ''.join('\\\\' if c == '\\' else '\\"' if c == '"' else '\\n' if c == '\n' else '\\r' if c == '\r' else c if 32 <= ord(c) < 127 else ''.join('\\u%04x' % int.from_bytes(c.encode('utf-16-be')[i:i + 2], 'big') for i in range(0, len(c.encode('utf-16-be')), 2)) for c in t) + '"'
L = [p[i:i + 12000] for i in range(0, len(p), 12000)]
s = 'package fr.utillage.transfert;\n\n/** Fabriqué par outils/construire.py à partir de web/page/ : ne pas modifier à la main. */\nfinal class PagePartage {\n    private PagePartage() { }\n    private static String page;\n    static synchronized String html() {\n        if (page == null) page = new StringBuilder()' + ''.join('\n            .append(P%d)' % i for i in range(len(L))) + '.toString();\n        return page;\n    }\n' + ''.join('    private static final String P%d = %s;\n' % (i, java(x)) for i, x in enumerate(L)) + '}\n'
open(os.path.join(R, 'java/fr/utillage/transfert/PagePartage.java'), 'w', encoding='utf-8').write(s); print('PagePartage.java', len(p) // 1024, 'Ko,', len(L), 'morceaux')
